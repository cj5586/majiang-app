/* 青岛麻将 · 免费版（小程序 web-view 专用）
 *
 * 小程序不能有虚拟支付，也不能放激励视频广告，所以带 ?free=1 打开时：
 *   - 首页「充值」入口、等待房间和结算页的「看广告借分」全部隐藏（样式在 css/base.css 的 body.free）
 *   - 不查钱包、不拉广告，分数见底也不跳广告
 *   - 开局分给足，不靠借分也能一直打
 * App 和网页版不带这个参数，行为和以前完全一样。
 */
'use strict';

(function () {
    if (!/[?&]free=1/.test(location.search)) {
        return;
    }
    document.body.classList.add('free');

    // 免费版没有充值，开局分给足：正常打几十局也输不到 0，不会出现「分数见底」
    var FREE_INITIAL_SCORE = 500;
    var origLoadSettings = loadSettings;
    loadSettings = function () {
        var value = origLoadSettings();
        value.initialScore = FREE_INITIAL_SCORE;
        // 服务端看到 freeMode 就不卡「借分」：见底直接补分（老昵称记着负分也能开局）
        value.freeMode = true;
        return value;
    };

    // 钱包、广告、借分整条链路都不走：这些接口在免费部署里没有，界面也用不上
    refreshWallet = function () {
        return Promise.resolve(0);
    };
    isBrokeMessage = function () {
        return false;
    };
    startRewardedAd = function () {
        toast('免费版不限分，直接开局');
    };
})();
