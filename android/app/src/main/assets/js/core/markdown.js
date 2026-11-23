/* 青岛麻将 · 文档渲染：把 RULES / CHANGELOG 的 markdown 转成规则页与更新日志 */
'use strict';

/* ------------------------------------------------------------------ */
/* 规则说明：读服务端的 RULES.md，前端渲染成可读的说明页                  */
/* ------------------------------------------------------------------ */

var rulesLoaded = false;

function inlineMarkdown(text) {
    return escapeHtml(text)
        .replace(/`([^`]+)`/g, '<code>$1</code>')
        .replace(/!\[([^\]]*)\]\(([^)\s]+)\)/g, '<img alt="$1" src="$2" loading="lazy"/>')
        .replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noopener">$1</a>')
        .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
        .replace(/(^|[^*])\*([^*\n]+)\*/g, '$1<em>$2</em>');
}

function splitTableRow(row) {
    var s = row.trim().replace(/^\|/, '').replace(/\|$/, '');
    var cells = s.split('|');
    for (var i = 0; i < cells.length; i++) {
        cells[i] = cells[i].trim();
    }
    return cells;
}

function tableHtml(head, rows) {
    var out = ['<table><thead><tr>'];
    for (var i = 0; i < head.length; i++) {
        out.push('<th>' + inlineMarkdown(head[i]) + '</th>');
    }
    out.push('</tr></thead><tbody>');
    for (var r = 0; r < rows.length; r++) {
        out.push('<tr>');
        for (var c = 0; c < rows[r].length; c++) {
            out.push('<td>' + inlineMarkdown(rows[r][c]) + '</td>');
        }
        out.push('</tr>');
    }
    out.push('</tbody></table>');
    return out.join('');
}

/** 极简 markdown 渲染：标题 / 列表 / 表格 / 引用 / 粗斜体 / 行内代码 / 图片链接 / 分隔线 */
function renderMarkdown(md) {
    var lines = md.replace(/\r\n?/g, '\n').split('\n');
    var html = [];
    var i = 0;

    function isListLine(text) {
        return /^\s*([-*]|\d+\.)\s+/.test(text);
    }

    function isSpecial(text) {
        var t = text.trim();
        return !t || /^#{1,6}\s/.test(t) || t.charAt(0) === '|' || t.charAt(0) === '>'
            || isListLine(text) || /^(-{3,}|\*{3,}|_{3,})$/.test(t);
    }

    while (i < lines.length) {
        var line = lines[i];
        var trimmed = line.trim();

        if (!trimmed) {
            i++;
            continue;
        }

        if (/^(-{3,}|\*{3,}|_{3,})$/.test(trimmed)) {
            html.push('<hr/>');
            i++;
            continue;
        }

        var head = /^(#{1,6})\s+(.*)$/.exec(trimmed);
        if (head) {
            var level = head[1].length;
            html.push('<h' + level + '>' + inlineMarkdown(head[2]) + '</h' + level + '>');
            i++;
            continue;
        }

        if (trimmed.charAt(0) === '|' && i + 1 < lines.length
            && /^\|?[\s:|-]+\|?$/.test(lines[i + 1].trim())
            && lines[i + 1].indexOf('-') >= 0) {
            var header = splitTableRow(trimmed);
            i += 2;
            var rows = [];
            while (i < lines.length && lines[i].trim().charAt(0) === '|') {
                rows.push(splitTableRow(lines[i].trim()));
                i++;
            }
            html.push(tableHtml(header, rows));
            continue;
        }

        if (trimmed.charAt(0) === '>') {
            var quote = [];
            while (i < lines.length && lines[i].trim().charAt(0) === '>') {
                quote.push(lines[i].trim().replace(/^>\s?/, ''));
                i++;
            }
            html.push('<blockquote>' + inlineMarkdown(quote.join(' ')) + '</blockquote>');
            continue;
        }

        if (isListLine(line)) {
            var ordered = /^\s*\d+\./.test(line);
            var items = [];
            while (i < lines.length) {
                var lm = /^(\s*)([-*]|\d+\.)\s+(.*)$/.exec(lines[i]);
                if (!lm) {
                    break;
                }
                var indent = lm[1].replace(/\t/g, '    ').length;
                items.push('<li' + (indent >= 2 ? ' class="sub"' : '') + '>'
                    + inlineMarkdown(lm[3]) + '</li>');
                i++;
                // 列表项下的续行（说明文字）并回上一项
                while (i < lines.length && !isSpecial(lines[i])) {
                    items[items.length - 1] = items[items.length - 1]
                        .replace(/<\/li>$/, ' ' + inlineMarkdown(lines[i].trim()) + '</li>');
                    i++;
                }
            }
            var tag = ordered ? 'ol' : 'ul';
            html.push('<' + tag + '>' + items.join('') + '</' + tag + '>');
            continue;
        }

        var para = [];
        while (i < lines.length && !isSpecial(lines[i])) {
            para.push(lines[i].trim());
            i++;
        }
        if (para.length) {
            html.push('<p>' + para.map(inlineMarkdown).join('<br/>') + '</p>');
        }
    }
    return html.join('\n');
}

async function openRules() {
    // 规则入口现在挂在设置弹窗里：先把设置收起来，别两个弹窗叠在一起
    hide($('settingsModal'));
    show($('rulesModal'));
    if (rulesLoaded) {
        return;
    }
    var body = $('rulesBody');
    body.innerHTML = '<p class="rules-loading">正在加载规则…</p>';
    try {
        var res = await fetch('/api/rules');
        if (!res.ok) {
            throw new Error('HTTP ' + res.status);
        }
        body.innerHTML = renderMarkdown(await res.text());
        rulesLoaded = true;
        body.scrollTop = 0;
    } catch (e) {
        body.innerHTML = '<p class="rules-loading">规则加载失败：' + escapeHtml(e.message)
            + '</p><p class="rules-loading">请稍后重试。</p>';
    }
}

/* ------------------------------------------------------------------ */
/* 更新日志：读服务端的 CHANGELOG.md，点「日志」按钮时弹窗展示          */
/* ------------------------------------------------------------------ */

var changelogLoaded = false;

/** 打开更新日志弹窗：第一次打开才去拉文档，之后再点直接用已经渲染好的内容 */
async function openChangelog() {
    // 同上：日志入口也挪进了设置，开之前先把设置收起来
    hide($('settingsModal'));
    var modal = $('changelogModal');
    if (modal) {
        show(modal);
    }
    await loadChangelog();
    var body = $('changelogBody');
    if (body && changelogLoaded) {
        body.scrollTop = 0;
    }
}

async function loadChangelog() {
    var body = $('changelogBody');
    if (!body || changelogLoaded) {
        return;
    }
    try {
        var res = await fetch('/api/changelog');
        if (!res.ok) {
            throw new Error('HTTP ' + res.status);
        }
        body.innerHTML = renderMarkdown(await res.text());
        changelogLoaded = true;
    } catch (e) {
        body.innerHTML = '<p class="rules-loading">更新日志加载失败：' + escapeHtml(e.message) + '</p>';
    }
}

function bindRules() {
    var openers = ['btnOpenRules', 'btnOpenRulesLobby', 'btnOpenRulesGame'];
    for (var i = 0; i < openers.length; i++) {
        var btn = $(openers[i]);
        if (btn) {
            btn.addEventListener('click', openRules);
        }
    }
    $('btnCloseRules').addEventListener('click', function () {
        hide($('rulesModal'));
    });
    $('btnCloseRulesMask').addEventListener('click', function () {
        hide($('rulesModal'));
    });
    $('btnOpenChangelog').addEventListener('click', openChangelog);
    $('btnCloseChangelog').addEventListener('click', function () {
        hide($('changelogModal'));
    });
    $('btnCloseChangelogMask').addEventListener('click', function () {
        hide($('changelogModal'));
    });
    window.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') {
            hide($('rulesModal'));
            hide($('changelogModal'));
            hide($('historyModal'));
            // 确认框按 Esc 等同于点「取消」
            if (typeof closeConfirm === 'function') {
                closeConfirm();
            }
        }
    });
}
