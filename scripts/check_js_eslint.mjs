/**
 * ESLint 门禁：把 {@code eslint.config.mjs} 里的规则跑一遍。
 *
 * <p>为什么要有这一步：2.0.188 的「战绩点不开」是 `bar.setAttribute('d', d)` 里
 * `d` 从来没声明过。`node --check` 只查语法，查不出漏声明；单测又刚好没覆盖到那段，
 * 结果一路躺到真机才炸。ESLint 的 no-undef 能在提测前就把它拦下来。
 *
 * <p>为什么用 Node API 而不是命令行：直接 `import('eslint')` 能判断有没有装依赖，
 * 没装的时候给一句人话提示，而不是抛一堆 MODULE_NOT_FOUND。
 *
 * <p>用法：node scripts/check_js_eslint.mjs，有问题退出码 1。
 */
import path from 'node:path';

const PROJECT_ROOT = path.resolve(import.meta.dirname, '..');

/** 要检查的源码范围：Android 前端那 42 个 js。 */
const LINT_TARGETS = [
    'android/app/src/main/assets/js/**/*.js',
    // iOS 那份是同一套代码的买断版副本，2026-12-11 起一并纳入门禁：
    // 那边删掉了充值/广告，全局符号池比安卓小，漏一个声明同样会真机才炸
    'apple/www/js/**/*.js',
];

let eslintModule;
try {
    eslintModule = await import('eslint');
} catch (error) {
    // 没装依赖不算代码问题，但要让人看见「这次没查」，别以为查过了
    console.log('跳过 ESLint：还没装前端开发依赖（在项目根执行 npm install 后就会生效）');
    process.exit(0);
}

const eslint = new eslintModule.ESLint({ cwd: PROJECT_ROOT });
const results = await eslint.lintFiles(LINT_TARGETS);
const formatter = await eslint.loadFormatter('stylish');
const report = await formatter.format(results);

const errorCount = results.reduce((sum, item) => sum + item.errorCount, 0);
const warningCount = results.reduce((sum, item) => sum + item.warningCount, 0);

if (errorCount > 0 || warningCount > 0) {
    console.error(report.trim());
    console.error('ESLint 未通过：' + errorCount + ' 个错误，' + warningCount + ' 个警告');
    process.exit(1);
}

console.log('ESLint 通过：' + results.length + ' 个文件，无错误无警告');
