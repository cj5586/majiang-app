/**
 * OO-16：前端语法检查 —— 对 assets 下每个 .js 跑一遍 node --check。
 *
 * <p>releaseCheck 里挂的就是这个脚本。历史上「改名后还在引用旧名」这类错误，
 * node --check 抓不到（属于运行时 ReferenceError），但至少语法层面的错别字、
 * 漏括号、BOM 之外的结构性问题能在提测前拦住。
 *
 * <p>用法：node scripts/check_js_syntax.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';

const ASSETS_JS = path.resolve(import.meta.dirname, '..', 'android', 'app', 'src', 'main', 'assets');

/** 递归收集 .js 文件。 */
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

const files = collectJsFiles(ASSETS_JS, []);
const failures = [];

for (const file of files) {
    try {
        execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
    } catch (error) {
        const detail = String(error.stderr || error.message || '').split('\n').slice(0, 4).join(' ');
        failures.push(path.relative(ASSETS_JS, file) + '：' + detail);
    }
}

if (failures.length) {
    console.error('前端语法检查未通过：');
    for (const item of failures) {
        console.error(' - ' + item);
    }
    process.exit(1);
}

console.log('前端语法检查通过：' + files.length + ' 个 js 文件');
