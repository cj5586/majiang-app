# 下发字段清单（自动生成，勿手改）

由 `scripts/check_api_fields.py --write` 从 `GameView.java` / `ApiRouter.java` 的实际
`put(...)` 调用抽取。改了下发字段就重跑一次，别手工补。

- `view` 顶层字段（GameView）：82 个
- state 外层包装字段（ApiRouter data）：58 个
- 前端 `view.xxx` 读取：74 个字段

## 状态顶层字段（GameView view.put）

| 字段 | 前端读取处 |
| --- | --- |
| `allReady` | 1 处（android/app/src/main/assets/js/screens/lobby.js:183） |
| `anGangCodes` | 1 处（android/app/src/main/assets/js/table/hand.js:269） |
| `awaitRoll` | 3 处（android/app/src/main/assets/js/table/dice.js:717） |
| `buGangCodes` | 1 处（android/app/src/main/assets/js/table/hand.js:276） |
| `chiOptions` | 1 处（android/app/src/main/assets/js/table/hand.js:262） |
| `currentSeat` | 25 处（android/app/src/main/assets/js/core/audio.js:2135） |
| `dealBatch` | 1 处（android/app/src/main/assets/js/table/table.js:482） |
| `dealBatches` | 1 处（android/app/src/main/assets/js/table/table.js:480） |
| `dealDice` | 4 处（android/app/src/main/assets/js/table/dice.js:497） |
| `dealDice2` | 3 处（android/app/src/main/assets/js/table/dice.js:498） |
| `dealSeat` | 3 处（android/app/src/main/assets/js/table/table.js:478） |
| `dealStep` | 1 处（android/app/src/main/assets/js/table/table.js:479） |
| `dealerDice` | **无人读取** |
| `dealerReason` | 2 处（android/app/src/main/assets/js/table/table.js:701） |
| `dealerSeat` | 18 处（android/app/src/main/assets/js/screens/result.js:29） |
| `diceDecide` | 1 处（android/app/src/main/assets/js/table/dice.js:717） |
| `diceRolls` | 1 处（android/app/src/main/assets/js/table/dice.js:306） |
| `discardLine` | 3 处（android/app/src/main/assets/js/table/table.js:349） |
| `drawnTileId` | 6 处（android/app/src/main/assets/js/table/hand.js:141） |
| `handName` | 1 处（android/app/src/main/assets/js/table/table.js:687） |
| `handNo` | 11 处（android/app/src/main/assets/js/core/history.js:128） |
| `hunCode` | 9 处（android/app/src/main/assets/js/core/history.js:202） |
| `hunDice` | 3 处（android/app/src/main/assets/js/table/dice.js:323） |
| `hunEnabled` | 4 处（android/app/src/main/assets/js/table/dice.js:731） |
| `hunIndicator` | 2 处（android/app/src/main/assets/js/table/dice.js:343） |
| `hunIndicatorCode` | 4 处（android/app/src/main/assets/js/table/wall.js:121） |
| `hunName` | 1 处（android/app/src/main/assets/js/table/table.js:691） |
| `hunSlot` | 2 处（android/app/src/main/assets/js/table/wall.js:181） |
| `initialScore` | 2 处（android/app/src/main/assets/js/screens/lobby.js:178） |
| `isOwner` | 4 处（android/app/src/main/assets/js/screens/lobby.js:127） |
| `lastDiscard` | 2 处（android/app/src/main/assets/js/table/table.js:269） |
| `lastEvent` | 1 处（android/app/src/main/assets/js/table/table.js:693） |
| `loanScore` | 2 处（android/app/src/main/assets/js/screens/lobby.js:175） |
| `logs` | 3 处（android/app/src/main/assets/js/core/history.js:205） |
| `myFlowers` | **无人读取** |
| `myFlowersOut` | **无人读取** |
| `myHand` | 1 处（android/app/src/main/assets/js/table/hand.js:139） |
| `myMelds` | **无人读取** |
| `myRolled` | 1 处（android/app/src/main/assets/js/table/dice.js:588） |
| `mySeat` | 28 处（android/app/src/main/assets/js/core/audio.js:2135） |
| `myToken` | **无人读取** |
| `niuMoreCodes` | 1 处（android/app/src/main/assets/js/table/hand.js:293） |
| `options` | 2 处（android/app/src/main/assets/js/table/bind.js:185） |
| `phase` | 29 处（android/app/src/main/assets/js/core/audio.js:2135） |
| `playerCount` | 1 处（android/app/src/main/assets/js/screens/lobby.js:204） |
| `players` | 8 处（android/app/src/main/assets/js/core/history.js:199） |
| `quitPenalty` | 1 处（android/app/src/main/assets/js/screens/lobby.js:205） |
| `remainingSeconds` | 3 处（android/app/src/main/assets/js/table/dice.js:681） |
| `replay` | 7 处（android/app/src/main/assets/js/core/history.js:178） |
| `result` | 4 处（android/app/src/main/assets/js/core/history.js:122） |
| `rollKind` | 4 处（android/app/src/main/assets/js/table/dice.js:581） |
| `rollSeat` | 4 处（android/app/src/main/assets/js/table/dice.js:583） |
| `rollWaitSeconds` | 2 处（android/app/src/main/assets/js/table/dice.js:642） |
| `rolledSeats` | 1 处（android/app/src/main/assets/js/table/dice.js:619） |
| `roomHandNo` | 4 处（android/app/src/main/assets/js/screens/result.js:227） |
| `roomId` | 8 处（android/app/src/main/assets/js/core/history.js:126） |
| `roomName` | 2 处（android/app/src/main/assets/js/core/history.js:187） |
| `roundIndex` | **无人读取** |
| `roundWind` | 1 处（android/app/src/main/assets/js/table/table.js:689） |
| `roundsPerTable` | 2 处（android/app/src/main/assets/js/screens/result.js:36） |
| `seq` | 3 处（android/app/src/main/assets/js/screens/nav.js:285） |
| `settings` | 4 处（android/app/src/main/assets/js/core/history.js:189） |
| `singlePlayer` | 1 处（android/app/src/main/assets/js/screens/lobby.js:209） |
| `status` | **无人读取** |
| `tableNo` | 6 处（android/app/src/main/assets/js/core/history.js:127） |
| `tableOver` | 1 处（android/app/src/main/assets/js/screens/result.js:33） |
| `tingDiscardIds` | 2 处（android/app/src/main/assets/js/table/bind.js:202） |
| `tingHints` | 1 处（android/app/src/main/assets/js/table/hand.js:168） |
| `turnSeconds` | **无人读取** |
| `unchanged` | 1 处（android/app/src/main/assets/js/screens/nav.js:282） |
| `waitingSeats` | **无人读取** |
| `wallCount` | 4 处（android/app/src/main/assets/js/table/table.js:690） |
| `wallFrontTaken` | 2 处（android/app/src/main/assets/js/table/wall.js:142） |
| `wallHoleStacks` | 1 处（android/app/src/main/assets/js/table/wall.js:145） |
| `wallSkipStacks` | 2 处（android/app/src/main/assets/js/table/wall.js:162） |
| `wallStacks` | 2 处（android/app/src/main/assets/js/table/wall.js:152） |
| `wallStacksDealerSide` | 3 处（android/app/src/main/assets/js/table/wall.js:30） |
| `wallStacksPerSide` | 3 处（android/app/src/main/assets/js/table/wall.js:25） |
| `wallStartSeat` | 2 处（android/app/src/main/assets/js/table/wall.js:46） |
| `wallTailTaken` | 2 处（android/app/src/main/assets/js/table/wall.js:143） |
| `wallTotalStacks` | 3 处（android/app/src/main/assets/js/table/wall.js:138） |
| `winHint` | 1 处（android/app/src/main/assets/js/table/table.js:800） |

## state 外层包装字段（ApiRouter data.put）

| 字段 | 前端读取处 |
| --- | --- |
| `adminConfirm` | **无人读取** |
| `avatar` | **无人读取** |
| `awarded` | **无人读取** |
| `balance` | **无人读取** |
| `channel` | **无人读取** |
| `channels` | **无人读取** |
| `cleared` | **无人读取** |
| `code` | **无人读取** |
| `dailyLimit` | **无人读取** |
| `deviceToken` | **无人读取** |
| `enabled` | **无人读取** |
| `exists` | **无人读取** |
| `highRisk` | **无人读取** |
| `identity` | **无人读取** |
| `lastTamperAt` | **无人读取** |
| `lastWriteFailAt` | **无人读取** |
| `maxYuan` | **无人读取** |
| `message` | **无人读取** |
| `messages` | **无人读取** |
| `minPairs` | **无人读取** |
| `minSeconds` | **无人读取** |
| `minYuan` | **无人读取** |
| `name` | **无人读取** |
| `orderNo` | **无人读取** |
| `paidAt` | **无人读取** |
| `pairs` | **无人读取** |
| `payReady` | **无人读取** |
| `played` | **无人读取** |
| `playedToday` | **无人读取** |
| `playerName` | **无人读取** |
| `players` | 8 处（android/app/src/main/assets/js/core/history.js:199） |
| `points` | **无人读取** |
| `rate` | **无人读取** |
| `reasons` | **无人读取** |
| `recentPlayed` | **无人读取** |
| `recentWins` | **无人读取** |
| `rechargeYuan` | **无人读取** |
| `remaining` | **无人读取** |
| `reward` | **无人读取** |
| `risk` | **无人读取** |
| `roomId` | 8 处（android/app/src/main/assets/js/core/history.js:126） |
| `score` | **无人读取** |
| `seat` | **无人读取** |
| `seconds` | **无人读取** |
| `single` | **无人读取** |
| `state` | **无人读取** |
| `status` | **无人读取** |
| `tamperCount` | **无人读取** |
| `tampered` | **无人读取** |
| `ticket` | **无人读取** |
| `tiers` | **无人读取** |
| `title` | **无人读取** |
| `token` | **无人读取** |
| `vip` | **无人读取** |
| `wins` | **无人读取** |
| `writeFailNote` | **无人读取** |
| `writeFailed` | **无人读取** |
| `yuan` | **无人读取** |

## 其余容器字段

嵌套结构（players / result / settings / melds 等元素）按接收者变量分组，供人工核对。

### GameView

| 容器变量 | 字段 |
| --- | --- |
| `c` | `codes`、`names` |
| `dealDice` | `a`、`b`、`seat2`、`total` |
| `dealDice2` | `a2`、`b2`、`sum`、`total2` |
| `dealerDice` | `a`、`b`、`total` |
| `hunDice` | `a`、`b`、`rerolls`、`total` |
| `ld` | `code`、`name`、`seat` |
| `m` | `code`、`h`、`id`、`k`、`m`、`name`、`t` |
| `mv` | `fromSeat`、`tiles`、`type` |
| `pv` | `ai`、`avatar`、`discards`、`disconnected`、`empty`、`flowers`、`flowersOut`、`hand`、`handCount`、`isMe`、`managed`、`melds`、`name`、`ready`、`score`、`seat`、`ting`、`title`、`token`、`totalScore`、`vip`、`wind` |
| `r` | `a`、`b`、`bankruptSeats`、`deltas`、`drawGame`、`flowerDeltas`、`flushDeltas`、`gangDeltas`、`handTurns`、`huDeltas`、`name`、`seat`、`summary`、`total`、`winners` |
| `s` | `aiLevel`、`allowChi`、`huangZhuangDouble`、`hunEnabled`、`kouTing`、`pingDu8`、`require258`、`selfDrawOnly`、`turnSeconds` |
| `view` | `allReady`、`anGangCodes`、`awaitRoll`、`buGangCodes`、`chiOptions`、`currentSeat`、`dealBatch`、`dealBatches`、`dealDice`、`dealDice2`、`dealSeat`、`dealStep`、`dealerDice`、`dealerReason`、`dealerSeat`、`diceDecide`、`diceRolls`、`discardLine`、`drawnTileId`、`handName`、`handNo`、`hunCode`、`hunDice`、`hunEnabled`、`hunIndicator`、`hunIndicatorCode`、`hunName`、`hunSlot`、`initialScore`、`isOwner`、`lastDiscard`、`lastEvent`、`loanScore`、`logs`、`myFlowers`、`myFlowersOut`、`myHand`、`myMelds`、`myRolled`、`mySeat`、`myToken`、`niuMoreCodes`、`options`、`phase`、`playerCount`、`players`、`quitPenalty`、`remainingSeconds`、`replay`、`result`、`rollKind`、`rollSeat`、`rollWaitSeconds`、`rolledSeats`、`roomHandNo`、`roomId`、`roomName`、`roundIndex`、`roundWind`、`roundsPerTable`、`settings`、`singlePlayer`、`status`、`tableNo`、`tableOver`、`tingDiscardIds`、`tingHints`、`turnSeconds`、`waitingSeats`、`wallCount`、`wallFrontTaken`、`wallHoleStacks`、`wallSkipStacks`、`wallStacks`、`wallStacksDealerSide`、`wallStacksPerSide`、`wallStartSeat`、`wallTailTaken`、`wallTotalStacks`、`winHint` |
| `wv` | `base`、`fromName`、`fromSeat`、`handTurn`、`multiplier`、`name`、`payText`、`score`、`seat`、`selfDraw`、`types`、`winTile` |

### ApiRouter

| 容器变量 | 字段 |
| --- | --- |
| `d` | `history`、`lines`、`name`、`restored`、`settings`、`skins`、`where` |
| `data` | `adminConfirm`、`avatar`、`awarded`、`balance`、`channel`、`channels`、`cleared`、`code`、`dailyLimit`、`deviceToken`、`enabled`、`exists`、`highRisk`、`identity`、`lastTamperAt`、`lastWriteFailAt`、`maxYuan`、`message`、`messages`、`minPairs`、`minSeconds`、`minYuan`、`name`、`orderNo`、`paidAt`、`pairs`、`payReady`、`played`、`playedToday`、`playerName`、`players`、`points`、`rate`、`reasons`、`recentPlayed`、`recentWins`、`rechargeYuan`、`remaining`、`reward`、`risk`、`roomId`、`score`、`seat`、`seconds`、`single`、`state`、`status`、`tamperCount`、`tampered`、`ticket`、`tiers`、`title`、`token`、`vip`、`wins`、`writeFailNote`、`writeFailed`、`yuan` |
| `info` | `id`、`name`、`ready` |
| `item` | `id`、`layers`、`name` |
| `light` | `seq`、`unchanged` |
| `m` | `bak`、`bytes`、`main`、`players`、`points`、`roomId`、`status`、`yuan` |
| `mine` | `avatar`、`peak`、`title` |
| `r` | `data`、`message`、`success` |
| `totals` | `lastSig`、`played`、`wins` |
| `view` | `seq`、`unchanged` |
