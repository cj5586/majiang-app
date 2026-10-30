/* 青岛麻将 · 视图挂载：把各段结构插到 body 开头，顺序就是页面层级 */
'use strict';

/**
 * index.html 只留骨架，页面结构按块放在 js/views/*.js 里。
 * 这里一次性插进去，避免每块都往 document 上挂事件、也免得 HTML 一个文件几百行。
 */
function mountViews() {
    document.body.insertAdjacentHTML('afterbegin',
        VIEW_HOME + VIEW_MODALS + VIEW_LOBBY + VIEW_TABLE + VIEW_DICE + VIEW_RESULT);
}
