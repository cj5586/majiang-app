/**
 * 前端单测的加载器（O-23）。
 *
 * <p>assets 里的 js 是浏览器脚本，不是 ESM/CJS 模块：一个个 IIFE 或全局函数声明，
 * 靠 index.html 里的 script 标签按顺序拼起来。所以这里不引打包器，
 * 直接用 node:vm 起一个干净上下文，把要测的那几个文件按顺序执行进去，
 * 顶层只有 var / function 声明，不碰 DOM，执行本身是安全的。
 *
 * <p>被测函数里如果用到 DOM 或别处的全局（{@code escapeHtml}、{@code tileName} 之类），
 * 在 {@code load} 之后往上下文里塞桩即可——函数调用时才查全局，塞进去就生效。
 */
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';

/** 仓库根（package.json 所在目录） */
export const ROOT = path.resolve(import.meta.dirname, '..');
/** 前端资源目录 */
export const JS_DIR = path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'js');

/**
 * 在独立上下文里执行若干前端脚本。
 *
 * @param {...string} files 相对 JS_DIR 的路径，按给定顺序执行
 * @returns {object} 上下文全局对象（可直接取里面的函数来测）
 */
export function load(...files) {
    const ctx = vm.createContext({ console });
    for (const rel of files) {
        const file = path.join(JS_DIR, rel);
        vm.runInContext(fs.readFileSync(file, 'utf8'), ctx, { filename: file });
    }
    return ctx;
}

/** 空棋盘：rows × cols，全是 null */
export function emptyBoard(rows, cols) {
    const board = [];
    for (let r = 0; r < rows; r++) {
        board.push(new Array(cols).fill(null));
    }
    return board;
}
