// 通过 api.github.com 的 Git Data API 把当前 HEAD 同步到远端分支。
// 用途：这台机器上 github.com 主站经常整段不通（git push 走的就是主站），
// 而 api.github.com 稳定可用，所以用 API 代替 git push。
//
// 原理：Git 的 blob SHA-1 是内容哈希，GitHub 与我们本地算出来的完全一致，
// 所以拿远端 tree 和本地 `git ls-tree -r HEAD` 一比，只会传真正变了的文件。
//
// 用法：node push-via-api.js <owner/repo> <branch> [--dry]
// 依赖：GH_TOKEN 或 `gh auth token` 的输出
const https = require('https');
const { execFileSync } = require('child_process');
const fs = require('fs');
const path = require('path');

const repo = process.argv[2];
const branch = process.argv[3] || 'app';
const dry = process.argv.includes('--dry');
if (!repo) {
  console.error('用法: node push-via-api.js owner/repo branch [--dry]');
  process.exit(2);
}

function token() {
  if (process.env.GH_TOKEN) return process.env.GH_TOKEN.trim();
  const gh = process.env.GH_EXE || 'gh';
  return execFileSync(gh, ['auth', 'token'], { encoding: 'utf8' }).trim();
}

const TOKEN = token();

function api(method, p, body) {
  return new Promise((resolve, reject) => {
    const data = body === undefined ? null : Buffer.from(JSON.stringify(body), 'utf8');
    const req = https.request(
      {
        host: 'api.github.com',
        path: '/repos/' + repo + p,
        method,
        headers: Object.assign(
          {
            Accept: 'application/vnd.github+json',
            'User-Agent': 'majiang-push-api',
            Authorization: 'Bearer ' + TOKEN,
            'X-GitHub-Api-Version': '2022-11-28',
          },
          data ? { 'Content-Type': 'application/json', 'Content-Length': data.length } : {}
        ),
      },
      (res) => {
        let chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const text = Buffer.concat(chunks).toString('utf8');
          let json = null;
          try {
            json = text ? JSON.parse(text) : null;
          } catch (e) {
            json = { raw: text };
          }
          if (res.statusCode >= 200 && res.statusCode < 300) resolve(json);
          else reject(new Error(method + ' ' + p + ' -> ' + res.statusCode + ': ' + text.slice(0, 400)));
        });
      }
    );
    req.on('error', reject);
    if (data) req.write(data);
    req.end();
  });
}

function git(args, cwd) {
  return execFileSync('git', args, { encoding: 'utf8', cwd, maxBuffer: 64 * 1024 * 1024 });
}

// 关键：内容要从 git 对象库里取（git cat-file blob），不能读工作区文件。
// 这台机器 core.autocrlf 会把工作区还原成 CRLF，而 blob 里存的是 LF，
// 两者 SHA 不同——读工作区会导致「永远在重传」而且把 CRLF 版本推上去。
function blobBytes(sha, cwd) {
  return execFileSync('git', ['cat-file', 'blob', sha], { cwd, maxBuffer: 64 * 1024 * 1024 });
}

function localTree(root) {
  const out = git(['-c', 'core.quotepath=false', 'ls-tree', '-r', 'HEAD'], root); // <mode> <type> <sha>\t<path>
  const map = new Map();
  for (const line of out.split('\n')) {
    if (!line.trim()) continue;
    const tab = line.indexOf('\t');
    const meta = line.slice(0, tab).split(' ');
    map.set(line.slice(tab + 1), { mode: meta[0], sha: meta[2] });
  }
  return map;
}

async function syncOnce() {
  const root = process.env.REPO_ROOT || process.cwd();
  const headSha = git(['rev-parse', 'HEAD'], root).trim();
  const message = git(['log', '-1', '--pretty=%B', 'HEAD'], root).trim();
  const authorName = git(['log', '-1', '--pretty=%an', 'HEAD'], root).trim();
  const authorEmail = git(['log', '-1', '--pretty=%ae', 'HEAD'], root).trim();

  let ref = null;
  try {
    ref = await api('GET', '/git/ref/heads/' + branch);
  } catch (e) {
    if (!String(e.message).includes('404')) throw e;
  }

  let baseTree = null;
  let remoteFiles = new Map();
  const parents = [];
  if (ref) {
    const tip = ref.object.sha;
    parents.push(tip);
    const commit = await api('GET', '/git/commits/' + tip);
    baseTree = commit.tree.sha;
    const tree = await api('GET', '/git/trees/' + baseTree + '?recursive=1');
    if (tree.truncated) throw new Error('远端 tree 太大被截断，换别的同步方式');
    for (const item of tree.tree) {
      if (item.type === 'blob') remoteFiles.set(item.path, { mode: item.mode, sha: item.sha });
    }
  }

  const files = localTree(root);
  const added = [];
  const deleted = [];
  for (const [p, v] of files) {
    const r = remoteFiles.get(p);
    if (!r || r.sha !== v.sha) added.push([p, v]);
  }
  for (const p of remoteFiles.keys()) if (!files.has(p)) deleted.push(p);

  console.log(`本地 ${files.size} 个文件 / 远端 ${remoteFiles.size} 个文件`);
  console.log(`需要上传 ${added.length} 个，删除 ${deleted.length} 个`);
  for (const [p] of added.slice(0, 20)) console.log('  + ' + p);
  if (added.length > 20) console.log('  …');
  for (const p of deleted.slice(0, 20)) console.log('  - ' + p);

  if (dry) {
    console.log('dry run，不提交');
    return;
  }
  if (added.length === 0 && deleted.length === 0) {
    console.log('内容已与远端一致，无需提交');
    return;
  }

  const entries = [];
  for (const [p, v] of added) {
    const buf = blobBytes(v.sha, root);
    const blob = await api('POST', '/git/blobs', { content: buf.toString('base64'), encoding: 'base64' });
    entries.push({ path: p, mode: v.mode === '100755' ? '100755' : '100644', type: 'blob', sha: blob.sha });
    console.log('上传 ' + p + ' -> ' + blob.sha.slice(0, 8) + (blob.sha === v.sha ? ' (与本地 blob 一致)' : ' (注意：内容 SHA 与本地不一致)'));
  }
  for (const p of deleted) {
    entries.push({ path: p, mode: '100644', type: 'blob', sha: null });
  }

  const tree = await api('POST', '/git/trees', baseTree ? { base_tree: baseTree, tree: entries } : { tree: entries });
  const commit = await api('POST', '/git/commits', {
    message,
    tree: tree.sha,
    parents,
    author: { name: authorName, email: authorEmail, date: new Date().toISOString() },
  });

  if (ref) await api('PATCH', '/git/refs/heads/' + branch, { sha: commit.sha, force: true });
  else await api('POST', '/git/refs', { ref: 'refs/heads/' + branch, sha: commit.sha });

  console.log('已提交到 ' + branch + ': ' + commit.sha);
  console.log('本地 HEAD=' + headSha + '（两边 SHA 会不同，tree 内容一致）');
}

// 这个网络下 api.github.com 时通时不通，整段重试：每轮都按远端最新 tree 重算差异，
// 中途失败只会多创建几个没人指向的 blob / commit，不会把仓库写歪。
const TRIES = Number(process.env.PUSH_TRIES || 8);
const GAP = Number(process.env.PUSH_GAP_MS || 20000);

(async () => {
  for (let i = 1; i <= TRIES; i++) {
    try {
      await syncOnce();
      return;
    } catch (e) {
      const net = /ETIMEDOUT|ECONNRESET|EAI_AGAIN|ENOTFOUND|socket hang up|timeout/i.test(e.message);
      console.error(`[第 ${i}/${TRIES} 次失败] ${e.message}`);
      if (!net || i === TRIES) process.exit(1);
      console.error(`${GAP / 1000}s 后重试…`);
      await new Promise((r) => setTimeout(r, GAP));
    }
  }
})();
