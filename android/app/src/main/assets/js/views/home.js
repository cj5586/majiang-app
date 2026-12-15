/* 青岛麻将 · 视图：首页（牌匾、模式卡片） */
'use strict';

var VIEW_HOME = `
<main id="home">
    <!-- .fx-orb 是背景那层暖光斑的实体：2.1.0 起 CSS 动画整体交给 JS 低帧调度，
         伪元素动不了，只能换一个真实元素来承接（省电模式下 .home-bg::after 直接不显示） -->
    <div class="home-bg"><i class="fx-orb"></i></div>

    <!-- 首页特效层：两道缓慢转的金色光束 + 几粒上浮的金尘。
         纯 CSS 动画、只用 transform/opacity，老内核（html.legacy）整层不显示 -->
    <div class="home-fx" aria-hidden="true">
        <i class="fx-ray r1"></i><i class="fx-ray r2"></i>
        <i class="fx-dust d1"></i><i class="fx-dust d2"></i><i class="fx-dust d3"></i><i class="fx-dust d4"></i>
        <i class="fx-dust d5"></i><i class="fx-dust d6"></i><i class="fx-dust d7"></i><i class="fx-dust d8"></i>
        <i class="fx-dust d9"></i><i class="fx-dust d10"></i>
        <i class="fx-warm"></i>
    </div>

    <header class="home-top">
        <div class="brand">
            <div class="seal">雀</div>
            <div>
                <h1><span class="brand-title">青岛麻将</span><i class="brand-line" aria-hidden="true"></i></h1>
                <div class="sub" id="homeSub">栈桥夜色 · 一桌四人 · 混牌翻番</div>
            </div>
        </div>
        <div class="home-actions">
            <div class="user" id="btnOpenProfile" role="button" tabindex="0">
                <span class="ava" id="homeAvatar">爸</span>
                <span class="nm" id="homePlayerName">玩家</span>
                <span class="pt"><b id="homeBalance">0</b><small>分</small></span>
            </div>
            <button class="ibtn" id="btnOpenWallet" title="支付">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><rect x="2.5" y="6" width="19" height="13" rx="2.5"/><path d="M2.5 10.5h19"/><circle cx="17" cy="14.8" r="1.4" fill="currentColor" stroke="none"/></svg>
            <em>支付</em></button>
            <button class="ibtn" id="btnOpenHistory" title="战绩">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><circle cx="12" cy="12" r="8.5"/><path d="M12 7v5.4l3.4 2"/></svg>
            <em>战绩</em></button>
            <button class="ibtn" id="btnOpenSettings" title="设置">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6"><circle cx="12" cy="12" r="3.2"/><path d="M19.4 13a7.9 7.9 0 0 0 0-2l2-1.6-2-3.4-2.4 1a8 8 0 0 0-1.7-1l-.4-2.5h-4l-.4 2.5a8 8 0 0 0-1.7 1l-2.4-1-2 3.4L4.6 11a7.9 7.9 0 0 0 0 2l-2 1.6 2 3.4 2.4-1a8 8 0 0 0 1.7 1l.4 2.5h4l.4-2.5a8 8 0 0 0 1.7-1l2.4 1 2-3.4-2-1.6z"/></svg>
            <em>设置</em></button>
        </div>
    </header>

    <div class="home-rules" id="homeRules">
        <span class="lbl">本桌规则</span>
    </div>

    <div class="home-grid">
        <article class="mode hero" id="modeSingle" role="button" tabindex="0">
            <i class="card-glow"></i><i class="mode-warm"></i>
            <div class="art">
                <span class="tag-rec">推荐</span>
                <!-- 原型是动态风扇，我们用 CSS 旋转替代，避免动画循环卡老机 -->
                <div class="fan" id="homeFan">
                    <i class="fan-glow"></i>
                    <div class="tile"><img class="face" src="images/tiles/19.png?v=2" alt="" draggable="false"></div>
                    <div class="tile"><img class="face" src="images/tiles/20.png?v=2" alt="" draggable="false"></div>
                    <div class="tile"><img class="face" src="images/tiles/21.png?v=2" alt="" draggable="false"></div>
                    <div class="tile"><img class="face" src="images/tiles/22.png?v=2" alt="" draggable="false"></div>
                    <div class="tile"><img class="face" src="images/tiles/23.png?v=2" alt="" draggable="false"></div>
                </div>
            </div>
            <div class="hero-call" aria-hidden="true">
                <i class="hc-glow"></i>
                <!-- 整身一张图：2026-12-11 与 PC 同步，原来的独立手掌层已去掉 -->
                <img class="hc-body" alt="" src="images/ui/hero-call.png"/>
                <span class="hc-dot d1"></span><span class="hc-dot d2"></span><span class="hc-dot d3"></span>
            </div>
            <h3>来来，三缺一了</h3>
            <p>三位电脑同桌，随时开局</p>
            <div class="push">
                <button class="btn gold big" id="btnSingleStart" type="button" style="width:100%"><i class="btn-halo"></i><span class="btn-label">开始单机对局</span></button>
            </div>
        </article>

        <article class="mode" id="modeOnline">
            <i class="card-glow"></i><i class="mode-warm"></i>
            <div class="art">
                <div class="net-art">
                    <span class="n ok" id="netMe">我<i><img src="images/tiles/30.png?v=2" alt="北" draggable="false"></i></span><span class="link"></span>
                    <span class="n ok" id="netFriend">张<i><img src="images/tiles/27.png?v=2" alt="东" draggable="false"></i></span><span class="link"></span>
                    <span class="n">?<i class="n-ring" aria-hidden="true"></i></span><span class="link"></span>
                    <span class="n">?<i class="n-ring" aria-hidden="true"></i></span>
                </div>
            </div>
            <h3>快快，就等你了</h3>
            <p>和好友同桌，同一 WiFi 建房间，蓝牙对战</p>
            <div class="push" style="display:flex;gap:8px">
                <button class="btn gold small" id="btnLanHost" type="button" style="flex:1">创建房间</button>
                <button class="btn ghost small" id="btnLanJoin" type="button" style="flex:1">搜索加入</button>
                <button class="btn ghost small" id="btnBtBattle" type="button" style="flex:1">蓝牙对战</button>
            </div>
        </article>

        <article class="mode" id="modeLink">
            <i class="card-glow"></i><i class="mode-warm"></i>
            <div class="art">
                <!-- 牌序按 6 列 2 行排：第 1 行六张散牌，第 2 行是「一对 22 隔着两个刚消掉的空槽」，
                     和 PC 首页连看卡是同一个叙事（中间那对是正在连的一对）。 -->
                <div class="link-art"><div class="lk-stage" id="lkStage"><div class="lk-home-board" id="lkHomeBoard">
                    <span class="lk-t"><img src="images/tiles/27.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/26.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/30.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/13.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/18.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/28.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t pair"><i class="lk-pair-glow"></i><img src="images/tiles/22.png?v=2" alt="" draggable="false"></span>
                    <i class="lk-hole"><i class="lk-wire"></i></i><i class="lk-hole"><i class="lk-spark"></i></i>
                    <span class="lk-t pair"><i class="lk-pair-glow"></i><img src="images/tiles/22.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/31.png?v=2" alt="" draggable="false"></span>
                    <span class="lk-t"><img src="images/tiles/9.png?v=2" alt="" draggable="false"></span>
                </div></div></div>
            </div>
            <h3>歇一会儿 · 连连看</h3>
            <p>138 张牌，相同对连消光，每天前 3 局有奖励</p>
            <div class="push">
                <button class="btn ghost big" id="btnLinkGame" type="button" style="width:100%">来一局</button>
            </div>
        </article>
    </div>

    <!-- 开局/建房失败的提示位：代码里一直在往 #homeMsg 写字，2.0.0 补回这个元素，否则一赋值就抛错、按钮点不动 -->
    <p class="home-msg" id="homeMsg"></p>


    <!-- 版本号挪到首页右下角：装完机一眼就能对上是哪一版 -->
    <span class="home-ver" id="homeVersion">v1.0.0</span>
</main>
`;
