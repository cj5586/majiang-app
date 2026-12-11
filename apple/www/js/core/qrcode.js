/* 青岛麻将 · 二维码生成（离线、无第三方依赖）
 *
 * 为什么自己写：本工程构建走 --offline，引不了 zxing / qrcode 这类库；
 * 而这里只需要一种很小的场景——房主把「扫码进房」的网址印成二维码。
 * 所以只实现 QR 标准的这一段：byte 模式、纠错等级 L、版本 1~6（数据上限 108 字节），
 * 足够放一条 http://IP:端口/?room=房号。范围小，才能逐位对着标准核对。
 *
 * 对外只有两个入口：
 *   qrMakeMatrix(文本)   → {size, modules}，modules[行][列] 为 true 表示黑格
 *   qrDrawToCanvas(...)  → 把矩阵画到 canvas 上
 */
'use strict';

/* 版本 → 几何与容量。块的写法是「块数 × 每块数据字节」，纠错字节每块相同。
 * 版本 1~6 的纠错 L 级只有单块（版本 6 是两块各 68 字节），不需要分组表。 */
var QR_VERSION_TABLE = [
    {version: 1, size: 21, dataBytes: 19, eccBytes: 7, blocks: 1},
    {version: 2, size: 25, dataBytes: 34, eccBytes: 10, blocks: 1},
    {version: 3, size: 29, dataBytes: 55, eccBytes: 15, blocks: 1},
    {version: 4, size: 33, dataBytes: 80, eccBytes: 20, blocks: 1},
    {version: 5, size: 37, dataBytes: 108, eccBytes: 26, blocks: 1},
    {version: 6, size: 41, dataBytes: 68, eccBytes: 18, blocks: 2}
];

/* 对齐图形中心坐标（版本 2 起有）。版本 6 也只在两处各放一个。 */
var QR_ALIGN_CENTERS = {
    1: [],
    2: [6, 18],
    3: [6, 22],
    4: [6, 26],
    5: [6, 30],
    6: [6, 34]
};

/* 纠错等级 L 在格式信息里是 01；掩码占 3 位，格式串共 15 位。 */
var QR_ECC_L_BITS = 1;
var QR_FORMAT_MASK = 0x5412;

/* GF(256) 的对数与反对数表：二维码纠错码在 GF(256) 上做多项式除法。 */
var QR_GF_EXP = new Array(256);
var QR_GF_LOG = new Array(256);
(function buildGaloisTables() {
    var value = 1;
    for (var index = 0; index < 255; index++) {
        QR_GF_EXP[index] = value;
        QR_GF_LOG[value] = index;
        value = value << 1;
        if (value & 0x100) {
            // 本原多项式 x^8 + x^4 + x^3 + x^2 + 1
            value ^= 0x11d;
        }
    }
    QR_GF_EXP[255] = QR_GF_EXP[0];
})();

/** GF(256) 乘法：查反对数表再查对数表，避免逐位相乘的溢出处理 */
function qrGaloisMultiply(left, right) {
    if (left === 0 || right === 0) {
        return 0;
    }
    return QR_GF_EXP[(QR_GF_LOG[left] + QR_GF_LOG[right]) % 255];
}

/** 按纠错字节数求生成多项式，返回除最高次项之外的系数（用于逐位取余） */
function qrGeneratorPolynomial(eccBytes) {
    var poly = [1];
    for (var index = 0; index < eccBytes; index++) {
        // 乘上 (x - α^index)
        var next = poly.concat([0]);
        for (var term = 0; term < poly.length; term++) {
            next[term + 1] ^= qrGaloisMultiply(poly[term], QR_GF_EXP[index]);
        }
        poly = next;
    }
    return poly.slice(1);
}

/** 一段数据算出纠错字节（多项式长除法取余数） */
function qrReedSolomon(bytes, eccBytes) {
    var generator = qrGeneratorPolynomial(eccBytes);
    var remainder = new Array(eccBytes);
    for (var index = 0; index < eccBytes; index++) {
        remainder[index] = 0;
    }
    for (var byteIndex = 0; byteIndex < bytes.length; byteIndex++) {
        var factor = bytes[byteIndex] ^ remainder[0];
        remainder.shift();
        remainder.push(0);
        if (factor !== 0) {
            for (var term = 0; term < eccBytes; term++) {
                remainder[term] ^= qrGaloisMultiply(factor, generator[term]);
            }
        }
    }
    return remainder;
}

/** 选一个放得下这段数据的版本；放不下就抛错，由调用方退到纯文本 */
function qrPickVersion(byteLength) {
    for (var index = 0; index < QR_VERSION_TABLE.length; index++) {
        var entry = QR_VERSION_TABLE[index];
        // 4 位模式 + 8 位字符计数（版本 1~9 都是 8 位）
        if (byteLength * 8 + 12 <= entry.dataBytes * entry.blocks * 8) {
            return entry;
        }
    }
    return null;
}

/** 把文本按 UTF-8 编成字节数组（自带编码器，不依赖 TextEncoder 是否存在） */
function qrTextToBytes(text) {
    var bytes = [];
    for (var index = 0; index < text.length; index++) {
        var code = text.charCodeAt(index);
        if (code < 0x80) {
            bytes.push(code);
        } else if (code < 0x800) {
            bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
        } else if (code >= 0xd800 && code <= 0xdbff && index + 1 < text.length) {
            // 代理对：换算成真正的大于 0xFFFF 的码位再编 4 字节
            var next = text.charCodeAt(index + 1);
            var full = 0x10000 + ((code - 0xd800) << 10) + (next - 0xdc00);
            bytes.push(0xf0 | (full >> 18), 0x80 | ((full >> 12) & 0x3f),
                0x80 | ((full >> 6) & 0x3f), 0x80 | (full & 0x3f));
            index++;
        } else {
            bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
        }
    }
    return bytes;
}

/**
 * 造出最终要画的矩阵。
 * @param {string} text 要编码的文本（这里是「扫码进房」的网址）
 * @returns {{size: number, modules: boolean[][]}} 行列均为 true 就是黑格
 */
function qrMakeMatrix(text) {
    var bytes = qrTextToBytes(String(text || ''));
    var versionEntry = qrPickVersion(bytes.length);
    if (!versionEntry) {
        throw new Error('内容太长，二维码放不下（上限约 108 字节）');
    }
    var codewords = qrBuildCodewords(bytes, versionEntry);
    var matrix = qrPlaceFunctionPatterns(versionEntry);
    qrPlaceDataBits(matrix, codewords);
    var bestMask = qrChooseMask(matrix, versionEntry);
    qrApplyMask(matrix, versionEntry, bestMask);
    qrWriteFormatBits(matrix, versionEntry, bestMask);
    return {size: versionEntry.size, modules: matrix};
}

/** 数据段 + 纠错段，按块交错成最终的码字序列 */
function qrBuildCodewords(bytes, versionEntry) {
    var capacityBits = versionEntry.dataBytes * versionEntry.blocks * 8;
    var bits = [];
    var pushBits = function (value, length) {
        for (var bit = length - 1; bit >= 0; bit--) {
            bits.push((value >> bit) & 1);
        }
    };
    pushBits(4, 4);                       // 模式指示符 0100：byte
    pushBits(bytes.length, 8);            // 字符计数（版本 1~9 为 8 位）
    for (var index = 0; index < bytes.length; index++) {
        pushBits(bytes[index], 8);
    }
    // 终止符最多 4 位，之后补 0 对齐到字节
    var terminator = Math.min(4, capacityBits - bits.length);
    pushBits(0, terminator);
    while (bits.length % 8 !== 0) {
        bits.push(0);
    }
    var dataCodewords = [];
    for (var offset = 0; offset < bits.length; offset += 8) {
        var value = 0;
        for (var bit = 0; bit < 8; bit++) {
            value = (value << 1) | bits[offset + bit];
        }
        dataCodewords.push(value);
    }
    // 剩余容量用 0xEC / 0x11 交替填满
    var padToggle = true;
    while (dataCodewords.length < versionEntry.dataBytes * versionEntry.blocks) {
        dataCodewords.push(padToggle ? 0xec : 0x11);
        padToggle = !padToggle;
    }
    // 按块切分，各自算纠错，再交错回写
    var blockData = [];
    var blockEcc = [];
    for (var block = 0; block < versionEntry.blocks; block++) {
        var slice = dataCodewords.slice(block * versionEntry.dataBytes,
            (block + 1) * versionEntry.dataBytes);
        blockData.push(slice);
        blockEcc.push(qrReedSolomon(slice, versionEntry.eccBytes));
    }
    var sequence = [];
    var maxData = versionEntry.dataBytes;
    for (var dataIndex = 0; dataIndex < maxData; dataIndex++) {
        for (var blockIndex = 0; blockIndex < versionEntry.blocks; blockIndex++) {
            sequence.push(blockData[blockIndex][dataIndex]);
        }
    }
    for (var eccIndex = 0; eccIndex < versionEntry.eccBytes; eccIndex++) {
        for (var eccBlock = 0; eccBlock < versionEntry.blocks; eccBlock++) {
            sequence.push(blockEcc[eccBlock][eccIndex]);
        }
    }
    return sequence;
}

/** 画定位图形、分隔线、时序图形、对齐图形，并预先留出格式信息的位置 */
function qrPlaceFunctionPatterns(versionEntry) {
    var size = versionEntry.size;
    var matrix = [];
    var reserved = [];
    for (var row = 0; row < size; row++) {
        matrix.push(new Array(size).fill(false));
        reserved.push(new Array(size).fill(false));
    }
    var setModule = function (moduleRow, moduleCol, dark) {
        matrix[moduleRow][moduleCol] = dark;
        reserved[moduleRow][moduleCol] = true;
    };
    // 三个角的定位图形：7×7 黑框 + 3×3 黑心
    var finderOrigins = [[0, 0], [0, size - 7], [size - 7, 0]];
    for (var finderIndex = 0; finderIndex < finderOrigins.length; finderIndex++) {
        var originRow = finderOrigins[finderIndex][0];
        var originCol = finderOrigins[finderIndex][1];
        for (var rowOffset = -1; rowOffset <= 7; rowOffset++) {
            for (var colOffset = -1; colOffset <= 7; colOffset++) {
                var targetRow = originRow + rowOffset;
                var targetCol = originCol + colOffset;
                if (targetRow < 0 || targetRow >= size || targetCol < 0 || targetCol >= size) {
                    continue;
                }
                var inRing = (rowOffset === 0 || rowOffset === 6 || colOffset === 0 || colOffset === 6)
                    && rowOffset >= 0 && rowOffset <= 6 && colOffset >= 0 && colOffset <= 6;
                var inCore = rowOffset >= 2 && rowOffset <= 4 && colOffset >= 2 && colOffset <= 4;
                setModule(targetRow, targetCol, inRing || inCore);
            }
        }
    }
    // 时序图形：第 6 行与第 6 列黑白相间
    for (var timing = 8; timing < size - 8; timing++) {
        var dark = (timing % 2 === 0);
        setModule(6, timing, dark);
        setModule(timing, 6, dark);
    }
    // 对齐图形：5×5 黑框 + 1 格黑心
    var centers = QR_ALIGN_CENTERS[versionEntry.version] || [];
    for (var centerRow = 0; centerRow < centers.length; centerRow++) {
        for (var centerCol = 0; centerCol < centers.length; centerCol++) {
            var centerY = centers[centerRow];
            var centerX = centers[centerCol];
            // 与定位图形重叠的那些不画
            if ((centerY === 6 && centerX === 6)
                || (centerY === 6 && centerX === size - 7)
                || (centerY === size - 7 && centerX === 6)) {
                continue;
            }
            for (var yOffset = -2; yOffset <= 2; yOffset++) {
                for (var xOffset = -2; xOffset <= 2; xOffset++) {
                    var isDark = Math.abs(yOffset) === 2 || Math.abs(xOffset) === 2
                        || (yOffset === 0 && xOffset === 0);
                    setModule(centerY + yOffset, centerX + xOffset, isDark);
                }
            }
        }
    }
    // 固定黑格（标准里的 dark module，位置在 (size-8, 8)）
    setModule(size - 8, 8, true);
    // 格式信息：两个副本各 15 位，先占位，最后统一写值
    for (var formatIndex = 0; formatIndex < 9; formatIndex++) {
        if (formatIndex !== 6) {
            reserved[8][formatIndex] = true;
            reserved[formatIndex][8] = true;
        }
    }
    reserved[8][6] = true;
    reserved[6][8] = true;
    for (var tailIndex = 0; tailIndex < 8; tailIndex++) {
        reserved[size - 1 - tailIndex][8] = true;
        reserved[8][size - 1 - tailIndex] = true;
    }
    // 数据位要跳过这些格子，占用表单独存一份给 qrPlaceDataBits 用
    QR_RESERVED = reserved;
    return matrix;
}

/** 按 zigzag 顺序把码字位铺进矩阵（跳过功能图形与格式信息区） */
function qrPlaceDataBits(matrix, codewords) {
    var size = matrix.length;
    var bitIndex = 0;
    var totalBits = codewords.length * 8;
    var readBit = function (position) {
        return (codewords[position >> 3] >> (7 - (position & 7))) & 1;
    };
    // 方向按「处理到第几组列」交替，不能按列号算：中间跳过第 6 列（时序图形）时
    // 列号会跳一格，按列号算会让蛇形方向多翻一次，整片数据位错位。
    var columnPairIndex = 0;
    for (var columnPair = size - 1; columnPair >= 1; columnPair -= 2) {
        if (columnPair === 6) {
            // 第 6 列是时序图形，整列跳过，接着处理左边那一对
            columnPair = 5;
        }
        var upward = (columnPairIndex % 2) === 0;
        for (var step = 0; step < size; step++) {
            var row = upward ? size - 1 - step : step;
            for (var side = 0; side < 2; side++) {
                var col = columnPair - side;
                if (qrIsReserved(row, col)) {
                    continue;
                }
                if (bitIndex < totalBits) {
                    matrix[row][col] = readBit(bitIndex) === 1;
                    bitIndex++;
                } else {
                    // 剩余位按 0 填（标准允许，解码不影响）
                    matrix[row][col] = false;
                }
            }
        }
        columnPairIndex++;
    }
}

/* 占位标记：功能图形与格式信息区已经写过，数据位不能覆盖。
 * 为了不动 matrix 的布尔语义，这里单独记一份「已占用」表。 */
var QR_RESERVED = null;

/** 判断某个格是否属于功能图形/格式信息（不能放数据位，也不能被掩码取反） */
function qrIsReserved(row, col) {
    return QR_RESERVED !== null && QR_RESERVED[row] !== undefined && QR_RESERVED[row][col] === true;
}

/** 八种掩码，返回 true 表示这一格要取反 */
function qrMaskBit(maskIndex, row, col) {
    switch (maskIndex) {
        case 0: return (row + col) % 2 === 0;
        case 1: return row % 2 === 0;
        case 2: return col % 3 === 0;
        case 3: return (row + col) % 3 === 0;
        case 4: return (Math.floor(row / 2) + Math.floor(col / 3)) % 2 === 0;
        case 5: return ((row * col) % 2) + ((row * col) % 3) === 0;
        case 6: return (((row * col) % 2) + ((row * col) % 3)) % 2 === 0;
        case 7: return (((row + col) % 2) + ((row * col) % 3)) % 2 === 0;
        default: return false;
    }
}

/** 掩码只作用在数据区，功能图形不动 */
function qrApplyMask(matrix, versionEntry, maskIndex) {
    var size = versionEntry.size;
    for (var row = 0; row < size; row++) {
        for (var col = 0; col < size; col++) {
            if (qrIsReserved(row, col)) {
                continue;
            }
            if (qrMaskBit(maskIndex, row, col)) {
                matrix[row][col] = !matrix[row][col];
            }
        }
    }
}

/** 四种惩罚规则里取分值最低的掩码（标准推荐做法） */
function qrChooseMask(matrix, versionEntry) {
    var size = versionEntry.size;
    var bestIndex = 0;
    var bestScore = Number.MAX_VALUE;
    var probe = qrCopyMatrix(matrix, size);
    for (var maskIndex = 0; maskIndex < 8; maskIndex++) {
        qrApplyMask(probe, versionEntry, maskIndex);
        qrWriteFormatBits(probe, versionEntry, maskIndex);
        var score = qrPenaltyScore(probe, size);
        if (score < bestScore) {
            bestScore = score;
            bestIndex = maskIndex;
        }
        // 还原后再试下一种
        qrApplyMask(probe, versionEntry, maskIndex);
    }
    return bestIndex;
}

/** 深拷贝矩阵（试掩码时不能污染原矩阵） */
function qrCopyMatrix(matrix, size) {
    var copy = [];
    for (var row = 0; row < size; row++) {
        copy.push(matrix[row].slice(0));
    }
    return copy;
}

/** 标准里的四条惩罚：同色连续、2×2 同色、类定位图形、黑白比例 */
function qrPenaltyScore(matrix, size) {
    var score = 0;
    // 规则一：行/列上 5 格以上同色
    for (var row = 0; row < size; row++) {
        var runLength = 1;
        for (var col = 1; col < size; col++) {
            if (matrix[row][col] === matrix[row][col - 1]) {
                runLength++;
            } else {
                if (runLength >= 5) {
                    score += 3 + (runLength - 5);
                }
                runLength = 1;
            }
        }
        if (runLength >= 5) {
            score += 3 + (runLength - 5);
        }
    }
    for (var column = 0; column < size; column++) {
        var columnRun = 1;
        for (var rowIndex = 1; rowIndex < size; rowIndex++) {
            if (matrix[rowIndex][column] === matrix[rowIndex - 1][column]) {
                columnRun++;
            } else {
                if (columnRun >= 5) {
                    score += 3 + (columnRun - 5);
                }
                columnRun = 1;
            }
        }
        if (columnRun >= 5) {
            score += 3 + (columnRun - 5);
        }
    }
    // 规则二：2×2 同色块
    for (var blockRow = 0; blockRow < size - 1; blockRow++) {
        for (var blockCol = 0; blockCol < size - 1; blockCol++) {
            var corner = matrix[blockRow][blockCol];
            if (corner === matrix[blockRow][blockCol + 1]
                && corner === matrix[blockRow + 1][blockCol]
                && corner === matrix[blockRow + 1][blockCol + 1]) {
                score += 3;
            }
        }
    }
    // 规则三：出现 1:1:3:1:1 的类定位图形
    var pattern = [true, false, true, true, true, false, true];
    var matchesPattern = function (getValue, start, matrixSize) {
        for (var offset = 0; offset < pattern.length; offset++) {
            if (getValue(start + offset) !== pattern[offset]) {
                return false;
            }
        }
        // 前后必须各有 4 格白（越界按白算）
        for (var pad = 1; pad <= 4; pad++) {
            var before = start - pad;
            if (before >= 0 && getValue(before)) {
                return false;
            }
            var after = start + pattern.length + pad - 1;
            if (after < matrixSize && getValue(after)) {
                return false;
            }
        }
        return true;
    };
    for (var scanRow = 0; scanRow < size; scanRow++) {
        for (var scanCol = 0; scanCol + 7 <= size; scanCol++) {
            var rowGetter = (function (currentRow) {
                return function (position) {
                    return matrix[currentRow][position];
                };
            })(scanRow);
            if (matchesPattern(rowGetter, scanCol, size)) {
                score += 40;
            }
        }
    }
    for (var scanColumn = 0; scanColumn < size; scanColumn++) {
        for (var scanStart = 0; scanStart + 7 <= size; scanStart++) {
            var columnGetter = (function (currentColumn) {
                return function (position) {
                    return matrix[position][currentColumn];
                };
            })(scanColumn);
            if (matchesPattern(columnGetter, scanStart, size)) {
                score += 40;
            }
        }
    }
    // 规则四：黑白比例偏离 50% 的幅度
    var darkCount = 0;
    for (var countRow = 0; countRow < size; countRow++) {
        for (var countCol = 0; countCol < size; countCol++) {
            if (matrix[countRow][countCol]) {
                darkCount++;
            }
        }
    }
    var total = size * size;
    var percent = (darkCount * 100) / total;
    score += Math.floor(Math.abs(percent - 50) / 5) * 10;
    return score;
}

/** 15 位格式信息：纠错等级 + 掩码号，BCH 校验后异或固定掩码 */
function qrFormatBitsValue(maskIndex) {
    var data = (QR_ECC_L_BITS << 3) | maskIndex;
    var value = data << 10;
    for (var shift = 14; shift >= 10; shift--) {
        if ((value >> shift) & 1) {
            value ^= 0x537 << (shift - 10);
        }
    }
    return ((data << 10) | value) ^ QR_FORMAT_MASK;
}

/** 两个副本各写一遍格式信息（位置按标准固定：一个沿第 8 列竖排，一个沿第 8 行横排） */
function qrWriteFormatBits(matrix, versionEntry, maskIndex) {
    var size = versionEntry.size;
    var formatBits = qrFormatBitsValue(maskIndex);
    var readFormatBit = function (position) {
        return ((formatBits >> position) & 1) === 1;
    };
    // 第一副本：第 8 列竖排（跳过第 6 行时序列），下半段落到左下角
    for (var vertical = 0; vertical <= 14; vertical++) {
        if (vertical < 6) {
            matrix[vertical][8] = readFormatBit(vertical);
        } else if (vertical < 8) {
            matrix[vertical + 1][8] = readFormatBit(vertical);
        } else {
            matrix[size - 15 + vertical][8] = readFormatBit(vertical);
        }
    }
    // 第二副本：第 8 行横排（跳过第 6 列），尾部落到右上角
    for (var horizontal = 0; horizontal <= 14; horizontal++) {
        if (horizontal < 8) {
            matrix[8][size - 1 - horizontal] = readFormatBit(horizontal);
        } else if (horizontal === 8) {
            matrix[8][7] = readFormatBit(horizontal);
        } else {
            matrix[8][14 - horizontal] = readFormatBit(horizontal);
        }
    }
}

/**
 * 把矩阵画到 canvas 上（每个黑格一个方块，四周留 4 格静区）。
 * @param {HTMLCanvasElement} canvas 目标画布
 * @param {{size: number, modules: boolean[][]}} matrix qrMakeMatrix 的返回值
 * @param {number} pixelSize 画布边长（CSS 像素）
 */
function qrDrawToCanvas(canvas, matrix, pixelSize) {
    var quietZone = 4;
    var totalModules = matrix.size + quietZone * 2;
    // 位图按设备物理像素密度算：每个模块必须落在整数个物理像素上，再交给浏览器缩小显示。
    // 直接画成 CSS 尺寸的话，视网膜屏上一位图要放大三倍，模块边会被插值抹成一圈灰，
    // 相机取码时黑白边界变软，识别率跟着掉。
    var deviceRatio = (typeof window !== 'undefined' && window.devicePixelRatio)
        ? window.devicePixelRatio : 1;
    var targetPixels = Math.floor(pixelSize * deviceRatio);
    var scale = Math.max(1, Math.floor(targetPixels / totalModules));
    var canvasPixels = scale * totalModules;
    // 屏幕上还是 pixelSize 见方（cssPixels = 位图 / 物理比），两份尺寸都由这里算，
    // 样式表里不要再写死宽度，否则放大就白做了
    var cssPixels = canvasPixels / deviceRatio;
    canvas.width = canvasPixels;
    canvas.height = canvasPixels;
    canvas.style.width = cssPixels + 'px';
    canvas.style.height = cssPixels + 'px';
    var context = canvas.getContext('2d');
    context.fillStyle = '#ffffff';
    context.fillRect(0, 0, canvasPixels, canvasPixels);
    context.fillStyle = '#000000';
    for (var row = 0; row < matrix.size; row++) {
        for (var col = 0; col < matrix.size; col++) {
            if (!matrix.modules[row][col]) {
                continue;
            }
            var offsetX = (col + quietZone) * scale;
            var offsetY = (row + quietZone) * scale;
            context.fillRect(offsetX, offsetY, scale, scale);
        }
    }
}
