# 这台机器上怎么跟 GitHub 打交道

结论先说：**`github.com` 主站在这个网络里经常整段不通**（DNS 解析到的 IP 连不上，换成 `140.82.112.4`
偶尔能通、过几分钟又断）。`api.github.com` 时通时不通，但比主站稳得多。所以：

- `git push`（走主站）**经常失败**；
- 跑工作流、读运行结果、下产物（走 `api.github.com`）**基本可用**。

两个小工具就是为这个写的。

## 一、`gh-tunnel.js`：把 github.com 固定到能连的 IP

本机 DNS 把 `github.com` 指到 `20.205.243.166`（不通）。这个脚本在 `127.0.0.1:18080`
起一个只认 CONNECT 的隧道，把 `github.com` 的流量固定到 `140.82.112.4` / `140.82.113.4`：

```powershell
node apple/tools/github/gh-tunnel.js      # 前台跑着就行
$env:HTTPS_PROXY = "http://127.0.0.1:18080"
gh auth status                            # 现在 gh 能连上了
```

只监听回环地址，不对外开端口。IP 会漂，连不上就把 `PIN` 里的地址换掉（先用
`curl -sS -m 8 -o NUL -w "%{http_code}" --resolve github.com:443:140.82.112.4 https://github.com/` 试）。

## 二、`push-via-api.js`：用 API 代替 `git push`

`git push` 走不通、但 `api.github.com` 通的时候用它。原理：**Git 的 blob SHA 是内容哈希**，
GitHub 算出来的和我们本地一模一样，所以拿远端 tree（`GET /git/trees?recursive=1`）和本地
`git ls-tree -r HEAD` 一比，只上传真正变了的文件，再依次建 tree、建 commit、挪 ref。
一次改两三个文件通常只传几 KB。

```powershell
node apple/tools/github/push-via-api.js cj5586/majiang-app app --dry   # 先看差异
node apple/tools/github/push-via-api.js cj5586/majiang-app app         # 真推
```

- 需要 `GH_TOKEN`，或者本机装了 `gh` 并且 `gh auth token` 能出值（可用 `GH_EXE` 指定路径）。
- 失败会自动重试（默认 8 次、间隔 20 秒，可用 `PUSH_TRIES` / `PUSH_GAP_MS` 改）。
  每轮都按远端最新 tree 重算差异，中途断了只会多留几个没人指向的 blob，不会把仓库写歪。
- **注意**：API 建的 commit 与本地 HEAD 的 SHA **不一样**（committer 和提交时间是 GitHub 那边生成的）。
  内容（tree）一致，但别指望两边 SHA 对得上；后续推送一律以 API 这条为准。

## 三、日常顺序

1. 本地改代码、`git commit`（本地提交照常，SHA 只影响本地）。
2. 能 `git push github app` 就推；报 `schannel: failed to receive handshake` 或超时，就用
   `push-via-api.js`。
3. `gh workflow run ios-build.yml --repo cj5586/majiang-app --ref app` 触发构建（走 API）。
4. `gh run view <id> --repo ... --log-failed` 看失败步骤，或
   `gh api repos/.../actions/artifacts` 下产物。

## 四、之后域名能稳定访问时记得回头清理

隧道和 API 推送都是**绕路**。一旦这台机器或 CI 侧能正常访问 `github.com`，直接
`git push github app` 就行，这两个脚本可以当兜底留着。
