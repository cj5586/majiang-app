/**
 * BUG-129 的防复犯检查：静态 id 唯一性（每份前端各自独立统计）。
 *
 * <p>2026-12-12 首页连看牌阵用了 id="linkBoard"，和连连看游戏棋盘同名。
 * 两份模板都挂在同一个 DOM 里，$() 就是 document.getElementById，只返回靠前的那个，
 * 于是进一局连连看后 138 张游戏牌被写进首页那张卡、棋盘一片空白，返回首页也不复原。
 * 这类错误 node --check 抓不到（语法没问题），ESLint 也抓不到（跨文件），
 * 只有把同一份前端的所有模板拼起来按 id 去重才看得见。
 *
 * <p>Android 的 assets 与 iOS 的 apple/www 是同一套代码的两份副本，
 * 副本之间同名是正常的，所以两份各自统计、各自判断重复。
 *
 * <p>用法：node scripts/check_js_ids.mjs
 */
import fs from 'node:fs';
import path from 'node:path';

const PROJECT_ROOT = path.resolve(import.meta.dirname, '..');

/** 两份前端各自是一套独立副本，分开查、分开比。 */
const ASSETS_ROOTS = [
    path.join(PROJECT_ROOT, 'android', 'app', 'src', 'main', 'assets'),
    path.join(PROJECT_ROOT, 'apple', 'www'),
];

/** 只认写死的 id：动态拼接（含 + 、引号、模板占位）一律跳过。 */
const STATIC_ID_PATTERN = /id="([A-Za-z][\w-]*)"/g;

/**
 * 递归收集 .js 文件。
 *
 * @param {string} dir 目录
 * @param {string[]} bucket 结果容器
 * @returns {string[]} 结果容器
 */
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
 * 收集要扫的模板文件：index.html 与 js 目录下的全部 .js。
 *
 * @param {string} root 前端根目录
 * @returns {string[]} 绝对路径列表
 */
function collectTemplateFiles(root) {
    const files = [];
    const indexFile = path.join(root, 'index.html');
    if (fs.existsSync(indexFile)) {
        files.push(indexFile);
    }
    const scriptDir = path.join(root, 'js');
    if (fs.existsSync(scriptDir)) {
        collectJsFiles(scriptDir, files);
    }
    return files;
}

const failures = [];

for (const assetsRoot of ASSETS_ROOTS) {
    /** 当前这份副本里，id 到「出现位置」的映射。 */
    const occurrencesById = new Map();
    let scannedFileCount = 0;
    let scannedIdCount = 0;

    for (const file of collectTemplateFiles(assetsRoot)) {
        const relativePath = path.relative(PROJECT_ROOT, file).replaceAll('\\', '/');
        const lines = fs.readFileSync(file, 'utf8').split('\n');
        scannedFileCount += 1;
        for (let lineIndex = 0; lineIndex < lines.length; lineIndex += 1) {
            for (const match of lines[lineIndex].matchAll(STATIC_ID_PATTERN)) {
                const idValue = match[1];
                scannedIdCount += 1;
                if (!occurrencesById.has(idValue)) {
                    occurrencesById.set(idValue, []);
                }
                occurrencesById.get(idValue).push(relativePath + ':' + (lineIndex + 1));
            }
        }
    }

    const duplicates = [];
    for (const [idValue, where] of occurrencesById) {
        if (where.length > 1) {
            duplicates.push('  id="' + idValue + '" 出现 ' + where.length + ' 次：' + where.join('、'));
        }
    }

    const rootLabel = path.relative(PROJECT_ROOT, assetsRoot).replaceAll('\\', '/');
    if (duplicates.length) {
        failures.push({ root: rootLabel, duplicates });
    } else {
        console.log(rootLabel + '：' + scannedFileCount + ' 个模板文件、' +
            scannedIdCount + ' 处 id，无重复');
    }
}

if (failures.length) {
    console.error('静态 id 重复（同一 DOM 里会有多个同 id 元素，$() 只能拿到第一个）：');
    for (const failure of failures) {
        console.error('【' + failure.root + '】');
        for (const item of failure.duplicates) {
            console.error(item);
        }
    }
    console.error('修法：给其中一侧换个名字，样式与 JS 选择器同步改。');
    process.exit(1);
}

console.log('静态 id 唯一性通过');
