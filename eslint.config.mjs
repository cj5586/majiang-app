/**
 * 前端 ESLint 配置（阿里规约口径 + 爸爸的额外要求）。
 *
 * <p>为什么上 ESLint：2.0.188 那轮「战绩点不开」的根因是
 * `bar.setAttribute('d', d)` 里那个 `d` 从来没声明过。
 * `node --check` 只查语法，查不出这种漏声明，最后只能真机才发现。
 * ESLint 的 no-undef 能在提交前就把它拦下来。
 *
 * <p>为什么要把「项目全局符号」灌进 globals：
 * 这套前端不是 ES module。`index.html` 里是一个接一个的 `<script>`，
 * 顶层 `var` / `function` 天然就是 window 上的全局属性，文件之间互相调用
 * （比如各页面都在调 core/net.js 里的 `api()`）。
 * 如果不告诉 ESLint 这些名字，no-undef 会把所有跨文件调用都报成错误，几千条噪音。
 *
 * <p>为什么按文件分别生成 globals：
 * 如果把所有顶层名字一把塞给每个文件，文件里自己再 `var` 一次就会撞上
 * no-redeclare（「已定义为全局变量」），实测会多出 700 多条假错。
 * 所以每个文件只拿到「别的文件声明的名字」，自己声明过的名字不进本文件的 globals。
 *
 * <p>只查 Android 前端（assets/js）。iOS 那份 apple/www/js 是同一套代码的拷贝，
 * 等 iOS 线也改造时再接入，避免两边规则不同步。
 */
import js from '@eslint/js';
import globals from 'globals';
import fs from 'node:fs';
import path from 'node:path';

const PROJECT_ROOT = import.meta.dirname;
const ASSET_JS_ROOT = path.join(PROJECT_ROOT, 'android', 'app', 'src', 'main', 'assets', 'js');

/**
 * 原生壳通过 addJavascriptInterface 注入的对象（MainActivity 里叫 "MajiangNative"）。
 * 它不是浏览器标准全局，ESLint 不知道，得显式告诉它。
 */
const NATIVE_BRIDGE_GLOBALS = ['MajiangNative'];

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

/**
 * 抽出一个文件里「会变成全局的东西」。
 *
 * <p>分两类，用途不同：
 * <ul>
 *   <li>自己声明的（顶层 var / let / const / function / async function / class）：
 *       对别的文件来说是可用全局，对自己来说不是——自己已经声明了，
 *       不能再当成外来全局，否则 no-redeclare 会把每个顶层 var 都报一遍；</li>
 *   <li>挂到 window 上的（`window.foo = ...`）：算对外暴露，供别的文件用，
 *       但对自己不算声明（比如 tutorial.js 里 `window.showScreen = ...`
 *       包的是 nav.js 的 showScreen，它还得认得原来那个全局）。</li>
 * </ul>
 *
 * @param {string} source 文件内容
 * @returns {{declared: Set<string>, exposed: Set<string>}} 自己声明的 / 对外暴露的
 */
function collectExportedNames(source) {
    const declared = new Set();
    const exposed = new Set();
    // 源码是 CRLF 换行，必须把 \r 一起切掉，否则行尾锚点 $ 永远匹配不上（. 不匹配 \r）
    for (const line of source.split(/\r?\n/)) {
        // 显式挂 window 的：对外暴露，但不算本文件声明
        const onWindow = line.match(/^\s*window\.([A-Za-z_$][\w$]*)\s*=/);
        if (onWindow) {
            exposed.add(onWindow[1]);
        }
        // 顶层函数声明，可能是 async function
        const fn = line.match(/^(?:async\s+)?function\s*\*?\s*([A-Za-z_$][\w$]*)/);
        if (fn) {
            declared.add(fn[1]);
            continue;
        }
        // 顶层 class
        const klass = line.match(/^class\s+([A-Za-z_$][\w$]*)/);
        if (klass) {
            declared.add(klass[1]);
            continue;
        }
        // 顶层 var / let / const，可能一次声明多个
        const vars = line.match(/^(?:var|let|const)\s+(.+)$/);
        if (vars) {
            const head = vars[1].replace(/;\s*$/, '');
            for (const piece of head.split(',')) {
                const item = piece.match(/^\s*([A-Za-z_$][\w$]*)\s*=/);
                if (item) {
                    declared.add(item[1]);
                }
            }
        }
    }
    return { declared, exposed };
}

/** 文件路径转成 ESLint 认的 POSIX 相对路径。 */
function toPosixRelative(file) {
    return path.relative(PROJECT_ROOT, file).split(path.sep).join('/');
}

const jsFiles = collectJsFiles(ASSET_JS_ROOT, []);
const declaredByFile = new Map();
const allKnownNames = new Set();

for (const file of jsFiles) {
    const names = collectExportedNames(fs.readFileSync(file, 'utf8'));
    declaredByFile.set(file, names.declared);
    for (const name of names.declared) {
        allKnownNames.add(name);
    }
    for (const name of names.exposed) {
        allKnownNames.add(name);
    }
}

const baseRules = {
    ...js.configs.recommended.rules,

    // 漏声明 / 重复声明：2.0.188 的事故就是这一类，必须拦
    'no-undef': 'error',
    'no-redeclare': 'error',
    'no-shadow': 'error',

    // 没用的变量：只看函数内部的局部变量。
    // 顶层声明不能查——这套前端是传统 script，顶层 var / function 就是别的文件的「导出」，
    // 在声明文件里当然没人用，no-unused-vars 会把它全当成垃圾（实测 90 多条全是这种）。
    // 函数参数也不查（事件回调、防抖包装里占位参数很常见）。
    'no-unused-vars': ['error', {
        vars: 'local',
        args: 'none',
        caughtErrors: 'none',
        varsIgnorePattern: '^_',
    }],

    // 这些写法写出来就是等着出事的
    'no-cond-assign': ['error', 'except-parens'],
    'no-fallthrough': 'error',
    'no-unreachable': 'error',
    'no-dupe-keys': 'error',
    'no-dupe-args': 'error',
    'no-dupe-else-if': 'error',
    'no-func-assign': 'error',
    'no-self-assign': 'error',
    'no-self-compare': 'error',
    'no-sparse-arrays': 'error',
    'no-unsafe-negation': 'error',
    'no-unsafe-optional-chaining': 'error',
    'use-isnan': 'error',
    'valid-typeof': 'error',
    'no-constant-condition': ['error', { checkLoops: false }],
    'no-empty': ['error', { allowEmptyCatch: true }],
};

/**
 * 生成每个文件的 globals：浏览器内建 + 原生桥接对象 + 别的文件声明的名字。
 * 本文件自己声明的名字不加进去，否则 no-redeclare 会把每个顶层 var 都报一遍。
 * 但「本文件里 window.foo = ...」不算声明，foo 仍要当成外来全局。
 */
const perFileConfigs = jsFiles.map((file) => {
    const ownDeclared = declaredByFile.get(file);
    const sharedGlobals = {};
    for (const name of allKnownNames) {
        if (!ownDeclared.has(name)) {
            sharedGlobals[name] = 'writable';
        }
    }
    for (const name of NATIVE_BRIDGE_GLOBALS) {
        sharedGlobals[name] = 'readonly';
    }
    return {
        files: [toPosixRelative(file)],
        languageOptions: {
            ecmaVersion: 2022,
            // 传统 script，不是 ES module
            sourceType: 'script',
            globals: {
                ...globals.browser,
                ...sharedGlobals,
            },
        },
        rules: baseRules,
    };
});

export default perFileConfigs;
