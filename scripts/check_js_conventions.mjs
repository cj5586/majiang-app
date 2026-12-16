/**
 * OO-15：前端代码约定门禁。
 *
 * <p>2.0.170 那轮 BUG-122~125 全是「两层循环都写了 var index」——
 * 语法合法、node --check 也过、单测（当时）也没覆盖到，最后只能上真机才看出来。
 * 这类问题靠肉眼守不住，所以在提测前用脚本扫一遍。
 *
 * <p>当前卡两条规则：
 * <ol>
 *   <li>嵌套循环变量不能同名（var 是函数级作用域，内层跑完会把外层的计数吃掉）；</li>
 *   <li>变量声明不能用单个字母（阿里规约的口径，也是爸爸的要求）。</li>
 * </ol>
 *
 * <p>2026-12-16 起也扫 iOS 侧的 apple/www/js（爸爸拍板扩过来）。两处根各扫各的，
 * 报告里的路径带上端前缀（android/… 或 apple/…），免得同名文件认错。
 *
 * <p>用法：node scripts/check_js_conventions.mjs，有问题退出码 1。
 */
import fs from 'node:fs';
import path from 'node:path';

const JS_ROOTS = [
    {
        label: 'android',
        dir: path.resolve(import.meta.dirname, '..', 'android', 'app', 'src', 'main', 'assets', 'js'),
    },
    {
        label: 'apple',
        dir: path.resolve(import.meta.dirname, '..', 'apple', 'www', 'js'),
    },
];

/**
 * 允许的单字母名。
 * <p>S 是全项目共用的前端状态对象（视图、房间、token 都在里头），
 * 几十个文件都在引用，改名风险远大于收益，这里明确豁免。
 */
const SINGLE_LETTER_ALLOW = new Set(['S']);

/** 递归收集所有 .js 文件。 */
function collectJsFiles(dir, bucket) {
    for (const name of fs.readdirSync(dir)) {
        const full = path.join(dir, name);
        if (fs.statSync(full).isDirectory()) {
            collectJsFiles(full, bucket);
        } else if (name.endsWith('.js')) {
            bucket.push(full);
        }
    }
    return bucket;
}

/**
 * 把注释、字符串、模板串替换成等长空白，保住行号。
 * <p>不做这一步的话，「字符串里写着 for (var i…)」这种也会被当成代码扫出来。
 *
 * @param {string} src 源码
 * @returns {string} 同样长度、但噪音被抹成空白的文本
 */
function stripNoise(src) {
    let out = '';
    let state = 0; // 0 正常 1 行注释 2 块注释 3 单引号 4 双引号 5 模板串
    for (let i = 0; i < src.length; i++) {
        const current = src[i];
        const next = src[i + 1];
        if (state === 0) {
            if (current === '/' && next === '/') {
                state = 1;
                out += '  ';
                i++;
                continue;
            }
            if (current === '/' && next === '*') {
                state = 2;
                out += '  ';
                i++;
                continue;
            }
            if (current === "'") {
                state = 3;
                out += ' ';
                continue;
            }
            if (current === '"') {
                state = 4;
                out += ' ';
                continue;
            }
            if (current === '`') {
                state = 5;
                out += ' ';
                continue;
            }
            out += current;
            continue;
        }
        if (state === 1) {
            out += current === '\n' ? '\n' : ' ';
            if (current === '\n') {
                state = 0;
            }
            continue;
        }
        if (state === 2) {
            if (current === '*' && next === '/') {
                out += '  ';
                i++;
                state = 0;
                continue;
            }
            out += current === '\n' ? '\n' : ' ';
            continue;
        }
        if (state === 3 || state === 4) {
            const quote = state === 3 ? "'" : '"';
            if (current === '\\') {
                out += '  ';
                i++;
                continue;
            }
            if (current === quote) {
                state = 0;
                out += ' ';
                continue;
            }
            out += current === '\n' ? '\n' : ' ';
            continue;
        }
        if (state === 5) {
            if (current === '\\') {
                out += '  ';
                i++;
                continue;
            }
            if (current === '`') {
                state = 0;
                out += ' ';
                continue;
            }
            out += current === '\n' ? '\n' : ' ';
            continue;
        }
    }
    return out;
}

/** 从 openIdx 处的左括号，找到与它配对的右括号下标。 */
function matchPair(text, openIdx, open, close) {
    let depth = 0;
    for (let i = openIdx; i < text.length; i++) {
        if (text[i] === open) {
            depth++;
        } else if (text[i] === close) {
            depth--;
            if (depth === 0) {
                return i;
            }
        }
    }
    return text.length - 1;
}

/** 行号（1 起）。 */
function lineOf(text, pos) {
    let lines = 1;
    for (let i = 0; i < pos; i++) {
        if (text[i] === '\n') {
            lines++;
        }
    }
    return lines;
}

const problems = [];
let scanned = 0;

for (const root of JS_ROOTS) {
  const files = collectJsFiles(root.dir, []);
  scanned += files.length;

  for (const file of files) {
    const rel = root.label + '/' + path.relative(root.dir, file).split(path.sep).join('/');
    const clean = stripNoise(fs.readFileSync(file, 'utf8'));

    // ---- 规则一：嵌套循环同名 ----
    const loops = [];
    const forPattern = /\bfor\s*\(/g;
    let forMatch;
    while ((forMatch = forPattern.exec(clean))) {
        const parenIndex = clean.indexOf('(', forMatch.index);
        const parenEnd = matchPair(clean, parenIndex, '(', ')');
        const header = clean.slice(parenIndex, parenEnd + 1);
        const declared = header.match(/\b(?:var|let|const)\s+([A-Za-z_$][A-Za-z0-9_$]*)/);
        if (!declared) {
            continue;
        }
        let bodyStart = parenEnd + 1;
        while (/\s/.test(clean[bodyStart])) {
            bodyStart++;
        }
        let bodyEnd;
        if (clean[bodyStart] === '{') {
            bodyEnd = matchPair(clean, bodyStart, '{', '}');
        } else {
            bodyEnd = clean.indexOf(';', bodyStart);
            if (bodyEnd < 0) {
                bodyEnd = clean.length - 1;
            }
        }
        loops.push({
            name: declared[1],
            start: forMatch.index,
            bodyStart,
            bodyEnd,
            line: lineOf(clean, forMatch.index),
        });
    }
    for (const outer of loops) {
        for (const inner of loops) {
            if (outer === inner || outer.name !== inner.name) {
                continue;
            }
            if (inner.start > outer.bodyStart && inner.start < outer.bodyEnd) {
                problems.push(
                    rel + ':' + inner.line + ' 循环变量 `' + inner.name + '` 与外层第 ' + outer.line
                    + ' 行同名（var 是函数级作用域，内层会把外层的计数吃掉）'
                );
            }
        }
    }

    // ---- 规则二：单字母变量 ----
    const lines = clean.split('\n');
    lines.forEach((line, index) => {
        const pattern = /\b(?:var|let|const)\s+([A-Za-z_$])\b\s*(=|\s*;|\s*,|\s*\))/g;
        let match;
        while ((match = pattern.exec(line))) {
            const name = match[1];
            if (SINGLE_LETTER_ALLOW.has(name)) {
                continue;
            }
            problems.push(rel + ':' + (index + 1) + ' 变量名只有一个字母 `' + name + '`，改成能读懂的词');
        }
    });
  }
}

if (problems.length) {
    console.error('前端约定检查未通过，共 ' + problems.length + ' 处：');
    for (const item of problems) {
        console.error(' - ' + item);
    }
    process.exit(1);
}

console.log('前端约定检查通过：' + scanned + ' 个文件（android + apple），无嵌套同名循环变量、无单字母变量');
