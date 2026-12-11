/**
 * OO-16：前端语法检查 —— 对每份前端的 js 跑一遍 node --check。
 *
 * <p>releaseCheck 里挂的就是这个脚本。历史上「改名后还在引用旧名」这类错误，
 * node --check 抓不到（属于运行时 ReferenceError），但至少语法层面的错别字、
 * 漏括号、BOM 之外的结构性问题能在提测前拦住。
 *
 * <p>2026-12-11 起覆盖两份前端：Android 的 assets 与 iOS 的 apple/www。
 * 两边是同一套代码的独立副本，只查一份等于把另一半漏在门外。
 *
 * <p>用法：node scripts/check_js_syntax.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

const PROJECT_ROOT = path.resolve(import.meta.dirname, '..');

/** 要检查的前端根目录：Android 与 iOS 各一份。 */
const ASSETS_ROOTS = [
    path.join(PROJECT_ROOT, 'android', 'app', 'src', 'main', 'assets'),
    path.join(PROJECT_ROOT, 'apple', 'www'),
];

/** 递归收集 .js 文件。 */
function collectJsFiles(dir, bucket) {
    if (!fs.existsSync(dir)) {
        return bucket;
    }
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

const failures = [];
let fileCount = 0;

for (const assetsRoot of ASSETS_ROOTS) {
    const files = collectJsFiles(assetsRoot, []);
    fileCount += files.length;
    for (const file of files) {
        try {
            execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
        } catch (error) {
            const detail = String(error.stderr || error.message || '').split('\n').slice(0, 4).join(' ');
            failures.push(path.relative(PROJECT_ROOT, file) + '：' + detail);
        }
    }
}

if (failures.length) {
    console.error('前端语法检查未通过：');
    for (const item of failures) {
        console.error(' - ' + item);
    }
    process.exit(1);
}

console.log('前端语法检查通过：' + fileCount + ' 个 js 文件');
