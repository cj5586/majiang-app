/* 青岛麻将 · 声音：背景音乐、碰吃杠扭胡的喊牌、出牌报牌、出牌催促 */

'use strict';

/*
 * 一个音频文件都不放：背景音乐和摸打牌的动静全用 Web Audio 现场合成，
 * 走五声音阶、短方波加噪声，听久了不吵也占不了几 KB。
 *
 * 碰、吃、杠、扭、胡这五下要喊出字来（「碰」「吃」「杠」「扭」「胡了」），
 * 交给系统朗读（speechSynthesis）：光听音效分不出是碰还是杠，喊一声就明白。
 * 系统没装中文语音包时说不出口，退回原来那套敲桌子的合成音，不能变成哑巴。
 */

var SOUND_KEY = 'qingdao.mahjong.sound';

/*
 * 三路音量各一条滑杆，0 就是关掉，不再用开关：
 * music 背景音乐、sfx 动作播报（碰吃杠扭胡 + 报牌 + 摸牌打牌）、voice 催促说话。
 * 默认 60 跟老版本那个 0.6 的总音量对齐，老玩家不用重新调。
 */
var SOUND_DEFAULTS = {music: 60, sfx: 60, voice: 60};

/**
 * 朗读音色和出牌报牌的档位另存一个键。
 *
 * <p>不跟三路音量挤在一起：那三个是 0~100 的数字，`soundSettings()` 会把
 * 里面的每一项都按音量折算，掺进字符串和枚举会把存档搅坏。
 */
var VOICE_KEY = 'qingdao.mahjong.voice';

/** 出牌报牌的三个档位：关键牌才说话 / 每张都念 / 干脆不念 */
var REPORT_MODES = ['key', 'all', 'off'];

/**
 * 音色角色：在系统音色之上叠一层语速和音高，把同一个语音包调出不同的人。
 *
 * <p>为什么要有这一层：系统里能装的中文语音包就那么几个（Windows 上通常
 * 两三个、安卓视引擎而定），光靠名字挑不出什么花样。而语速和音高一动，
 * 同一个嗓子立刻换个人：压低了是中年男声，抬上去是清亮女声，语速放慢
 * 就是慢性子。这是浏览器唯一能做的「变声」，比换语音包实在。
 *
 * <p>传的是**倍数**不是绝对值：各处朗读本来有自己快慢（喊牌比说话快），
 * 角色只在这个基础上缩放，两者不打架。
 *
 * <p>真人（明星）的声音做不出来：真人音色是有版权的录音，浏览器只能调参数，
 * 合成不出某个人的嗓子，这一点面板上也跟用户说清楚了。
 */
var VOICE_TONES = [
    {key: 'plain', label: '原声（不加工）', rate: 1, pitch: 1},
    {key: 'deep', label: '低沉大叔（慢、厚）', rate: 0.9, pitch: 0.72},
    {key: 'bright', label: '亮嗓门（快、冲）', rate: 1.12, pitch: 1.22},
    {key: 'lady', label: '清亮女声', rate: 1, pitch: 1.35},
    {key: 'sweet', label: '软糯小声', rate: 0.96, pitch: 1.52},
    {key: 'elder', label: '慢性子老头', rate: 0.78, pitch: 0.9},
    {key: 'granny', label: '慢悠悠老太太', rate: 0.86, pitch: 1.16},
    {key: 'kid', label: '小娃娃', rate: 1.05, pitch: 1.75},
    {key: 'fast', label: '快嘴（赶着打牌）', rate: 1.24, pitch: 1.02}
];

/**
 * 三个电脑牌搭子的人设：名字、借哪副嗓子、变速多少、想要男声还是女声。
 *
 * <p>名字由服务端给（Room.java 的 {@code AI_NICKNAMES}），这里照名字查嗓子——
 * 谁出牌、谁喊碰，就用谁的嗓门念，一桌听得出是三个人在打。两边名字必须一字不差，
 * 改了一边不改另一边，电脑就退回默认音色（功能不坏，只是听着又像一个人）。
 *
 * <p>{@code pack} 是预录音的包名（voices/ 目录，索引见 voice-pack.js）：
 * 语音包只做了三副嗓子——低音炮（男声）、亮嗓姐（清亮女声）、慢半拍（慢一点的年轻女声）。
 * 老头、小孩、老太太、小姑娘这四种人，靠「同一副嗓子 + 变速变调」分开：
 * 压低放慢是老头，抬高加快是小孩，慢慢说话的是老太太，快一点的是小姑娘。
 *
 * <p>{@code rate} 同时改语速和音高（播放录音时关掉「保持音高」，见 {@link playVoiceClip}）：
 * 0.84 听着就是个上了岁数的男声，1.28 就细成了孩子。
 * `tone` / `sex` 只在录音缺失时才用得上（老版本、或者新加的台词还没配音）。
 */
var AI_PERSONAS = [
    {name: '张大爷', pack: '低音炮', tone: 'elder', sex: '男', rate: 0.84},
    {name: '小豆子', pack: '亮嗓姐', tone: 'kid', sex: '男', rate: 1.28},
    {name: '王奶奶', pack: '亮嗓姐', tone: 'granny', sex: '女', rate: 0.88}
];

/**
 * 玩家自己的报牌借谁的嗓子。
 *
 * <p>语音包里只有三副嗓子、没有真人的录音，系统朗读在有些机器上又是空的，
 * 真人出牌干脆也借一副现成的：第四个人设「妞妞」，不跟桌上三台电脑重样，
 * 四个人一开口就分得出谁是谁（老头、小孩、老太太、小姑娘）。
 *
 * <p>{@code pack} 是录音包名，跟 {@link AI_PERSONAS} 一样按「同一副嗓子 + 变速变调」区分。
 */
var SELF_PERSONA = {name: '妞妞', pack: '慢半拍', tone: 'sweet', sex: '女', rate: 1.18};

/** 音乐再压一道：五声音阶循环本来就比喊牌响，不压会盖住人声 */
var MUSIC_TRIM = 0.5;

/**
 * 背景音乐文件（相对 index.html）。
 *
 * <p>有就用这首曲子循环放；文件不在、编码不支持，才退回下面代码合成的五声音阶。
 * 换曲子只换这个文件，不用动代码。
 */
var BGM_FILE = 'audio/bgm.m4a';

/** 曲子文件的响度：成品 mp3 是混过音的，比代码合成的鼓点响，再压一点才压得住牌桌音效 */
var BGM_FILE_TRIM = 0.55;

/** 拖动滑杆试听时，两声之间至少隔这么久（毫秒），不然会变成机关枪 */
var PREVIEW_GAP = 200;

/** 催出牌的话，随机挑一句 */
var URGES = [
    '快打牌啊，我等着呢',
    '不出牌，算命呢？',
    '我等到花儿都谢了',
    '别想了，出哪张都一样',
    '快点吧，牌都替你急'
];

/*
 * 背景音乐：照着斗地主的味道写的——C 大调、132 BPM、四小节一循环。
 * 主旋律走「一级→四级→五级→一级」的琶音爬升，底下一层八音盒似的泛音，
 * 再压「嘭-恰-嘭-恰」的鼓点，听着就是那种轻快又有点滑稽的劲儿。
 * 全部现场合成，不引外部音频：省体积，也没有版权的事。
 */
var BGM_BPM = 132;
/** 一个八分音符的秒数：四小节 × 八个八分音符就是一轮 */
var BGM_STEP = 60 / BGM_BPM / 2;

/** 主旋律：四小节 × 八个八分音符，0 是休止 */
var BGM_MELODY = [
    [523.25, 659.25, 783.99, 1046.50, 783.99, 659.25, 523.25, 0],
    [698.46, 880.00, 1046.50, 1396.91, 1046.50, 880.00, 698.46, 0],
    [783.99, 987.77, 1174.66, 1567.98, 1174.66, 987.77, 783.99, 0],
    [880.00, 987.77, 1046.50, 1174.66, 1046.50, 987.77, 880.00, 783.99]
];

/** 每小节的低音根音：C、F、G、C，跟旋律的走向对齐 */
var BGM_BASS = [130.81, 174.61, 196.00, 130.81];

/** 声音引擎的全部状态 */
var SoundBox = {
    ctx: null, master: null, sfxBus: null, musicBus: null,
    musicTimer: null, bgmOn: false, wantBgm: false, bound: false,
    // 曲子文件的播放器；bgmBroken 表示文件放不了（缺文件/编码不认识），之后别再试，直接用合成曲
    bgmAudio: null, bgmBroken: false,
    lastSfx: {}, timerSec: -1, timerUrged: false,
    // 朗读排队：上一句的优先级和时间，用来决定新的一句是抢还是让
    speechPriority: 0, speechAt: 0,
    // 系统有没有中文音色：null 表示还说不清（voices 是异步加载的）
    zhVoice: null,
    // 朗读的实时状态：正在说没有、下次排程的定时器、等它开口的看门狗
    speaking: false, speakTimer: null, speakWatch: null,
    // 当前挂在系统朗读队列上的那一句（见 utter）：cancel 之前要把它的 onerror 摘掉
    utterNow: null,
    // 等着说的话（见 speak 与 pumpSay）：录音和朗读共用这一条队，一句说完了才轮到下一句
    sayQueue: [], sayBusy: false,
    // 当前这句开口的时刻：卡死自愈用它判断等了多久（见 pumpSay）
    sayAt: 0,
    // 上一次主动掐话的时刻：Chrome 在 cancel 之后紧接着 speak 会吞掉新的一句，得隔一拍
    sayCancelAt: 0,
    // 系统朗读已经明确报过错：这一页面就别再试了，别再往哑巴接口里塞句子
    ttsBroken: false,
    // 选中的音色名（空 = 跟随系统挑第一个中文的）、出牌报牌的档位
    voiceName: '', reportMode: 'all',
    // 音色角色：在音色之上叠的语速/音高倍数，见 VOICE_TONES
    voiceTone: 'plain',
    // 上一句俏皮话的时间，见 banter.js 的冷却
    banterAt: 0
};

/**
 * 读声音设置，缺项补默认值，顺手把老存档折成新样子。
 *
 * <p>老存档是「三个开关 + 一个总音量」：开关是 true 的，就用那个总音量顶上，
 * 免得升级后玩家还得再调一遍。
 */
function soundSettings() {
    var saved = readStore(SOUND_KEY) || {};
    var legacy = typeof saved.volume === 'number' ? Math.round(saved.volume * 100) : -1;
    var out = {};
    for (var key in SOUND_DEFAULTS) {
        if (Object.prototype.hasOwnProperty.call(SOUND_DEFAULTS, key)) {
            out[key] = trackVolumeOf(saved[key], SOUND_DEFAULTS[key], legacy);
        }
    }
    return out;
}

/**
 * 把一个存档值折成 0~100 的音量。
 *
 * @param raw    存档里的原值：可能是 true/false，也可能已经是 0~100
 * @param dft    这一路的默认音量
 * @param legacy 老存档里的总音量（0~100），没有就是 -1
 * @returns {number} 0~100
 */
function trackVolumeOf(raw, dft, legacy) {
    if (raw === undefined || raw === null) {
        return dft;
    }
    if (raw === true) {
        return legacy >= 0 ? legacy : dft;
    }
    if (raw === false) {
        return 0;
    }
    var numberValue = Number(raw);
    return isNaN(numberValue) ? dft : Math.max(0, Math.min(100, Math.round(numberValue)));
}

/**
 * 存声音设置（只改传进来的字段）。
 *
 * @param patch 例如 {music: 30}
 */
function saveSoundSettings(patch) {
    var next = soundSettings();
    for (var key in patch) {
        if (Object.prototype.hasOwnProperty.call(patch, key)) {
            next[key] = trackVolumeOf(patch[key], SOUND_DEFAULTS[key], -1);
        }
    }
    writeStore(SOUND_KEY, next);
    applySoundVolume();
    if (next.music <= 0) {
        stopBgm(false);
    } else {
        // 音乐是一直在放的：拉到 0 是唯一的关闭方式，拉回来直接续上
        startBgm();
    }
    if (next.sfx <= 0 || next.voice <= 0) {
        // 刚把音量拉到 0，正在喊的那一声别拖着说完
        stopSpeech();
    }
}

/** 某一路响不响：music / sfx / voice，音量大于 0 就算开 */
function soundOn(kind) {
    return soundSettings()[kind] > 0;
}

/** 某一路的音量，化成 0~1 给总线和朗读用 */
function trackLevel(kind) {
    return soundSettings()[kind] / 100;
}

/** 把三路音量推到总线上；引擎还没建就不用管，建的时候会按存档值配好 */
function applySoundVolume() {
    // 曲子文件自己管音量（没走 musicBus），得单独推一次
    if (SoundBox.bgmAudio) {
        SoundBox.bgmAudio.volume = bgmFileLevel();
    }
    var ctx = SoundBox.ctx;
    if (!ctx) {
        return;
    }
    var currentTime = ctx.currentTime;
    if (SoundBox.sfxBus) {
        SoundBox.sfxBus.gain.setValueAtTime(trackLevel('sfx'), currentTime);
    }
    if (SoundBox.musicBus && SoundBox.bgmOn) {
        // 没在放音乐时 musicBus 是 0.0001，这里别去动它
        SoundBox.musicBus.gain.setValueAtTime(MUSIC_TRIM * trackLevel('music'), currentTime);
    }
}

/**
 * 建音频引擎（懒建）。
 *
 * <p>手机浏览器和安卓 WebView 都要求先被摸一下才许出声，
 * 这时建出来的 AudioContext 是 suspended，配合 {@link unlockAudio} 解开。
 *
 * @returns {AudioContext|null} 不支持时给 null
 */
function audioCtx() {
    if (SoundBox.ctx) {
        return SoundBox.ctx;
    }
    var AC = window.AudioContext || window.webkitAudioContext;
    if (!AC) {
        return null;
    }
    var ctx;
    try {
        ctx = new AC();
    } catch (e) {
        return null;
    }
    SoundBox.ctx = ctx;
    // master 只做收口，具体大小各走各的分轨，这样三路能分开调
    SoundBox.master = ctx.createGain();
    SoundBox.master.gain.value = 1;
    SoundBox.master.connect(ctx.destination);
    SoundBox.sfxBus = ctx.createGain();
    SoundBox.sfxBus.gain.value = trackLevel('sfx');
    SoundBox.sfxBus.connect(SoundBox.master);
    SoundBox.musicBus = ctx.createGain();
    SoundBox.musicBus.gain.value = MUSIC_TRIM * trackLevel('music');
    SoundBox.musicBus.connect(SoundBox.master);
    return ctx;
}

/** 解开「先摸一下才出声」的限制；多次调用没有副作用 */
function unlockAudio() {
    var ctx = audioCtx();
    if (ctx && ctx.state === 'suspended') {
        ctx.resume();
    }
    if (SoundBox.wantBgm && !SoundBox.bgmOn) {
        startBgm();
    }
}

/**
 * 播一个音。
 *
 * @param when 相对现在的延迟（秒）
 * @param freq 起始频率
 * @param dur  时长（秒）
 * @param type 波形
 * @param gain 峰值音量，别超过 .2
 * @param to   结束频率，给了就是滑音
 */
function toneAt(when, freq, dur, type, gain, to, bus) {
    var ctx = SoundBox.ctx;
    var osc = ctx.createOscillator();
    var gainNode = ctx.createGain();
    osc.type = type || 'triangle';
    osc.frequency.setValueAtTime(freq, when);
    if (to) {
        osc.frequency.exponentialRampToValueAtTime(to, when + dur);
    }
    // 极短的上坡代替「咔」的破音，再指数衰减，听着像敲一下木头
    gainNode.gain.setValueAtTime(0.0001, when);
    gainNode.gain.exponentialRampToValueAtTime(gain, when + 0.012);
    gainNode.gain.exponentialRampToValueAtTime(0.0001, when + dur);
    osc.connect(gainNode);
    gainNode.connect(bus || SoundBox.sfxBus);
    osc.start(when);
    osc.stop(when + dur + 0.03);
}

/**
 * 播一段噪声，做「牌碰桌子」的沙沙声。
 *
 * @param when 延迟
 * @param dur  时长
 * @param gain 音量
 * @param freq 带通中心频率，低一点像厚牌
 * @param bus  接到哪一路（背景音乐的鼓点要进 musicBus，才归音乐滑杆管）
 */
function noiseAt(when, dur, gain, freq, bus) {
    var ctx = SoundBox.ctx;
    var len = Math.max(1, Math.floor(ctx.sampleRate * dur));
    var buffer = ctx.createBuffer(1, len, ctx.sampleRate);
    var data = buffer.getChannelData(0);
    for (var index = 0; index < len; index++) {
        // 越往后越小，听感是「啪」不是「嘶」
        data[index] = (Math.random() * 2 - 1) * (1 - index / len);
    }
    var src = ctx.createBufferSource();
    src.buffer = buffer;
    var filter = ctx.createBiquadFilter();
    filter.type = 'bandpass';
    filter.frequency.value = freq || 2000;
    filter.Q.value = 1.1;
    var gainNode = ctx.createGain();
    gainNode.gain.value = gain;
    src.connect(filter);
    filter.connect(gainNode);
    gainNode.connect(bus || SoundBox.sfxBus);
    src.start(when);
}

/**
 * 牌桌动作的合成音表。
 *
 * <p>每个动作给一条能听出区别的节奏：碰是两声短促、吃是三声上行、
 * 杠是低沉三连、扭是一道滑音、胡是上行琶音收尾。
 *
 * <p>碰吃杠扭胡这五条现在只是**兜底**：正常情况下由 {@link ACTIONS} 喊字，
 * 只有在系统说不出人话（没语音包、被禁掉）时才退回这几段敲桌声。
 */
var SFX = {
    draw: function (t) {
        noiseAt(t, 0.06, 0.10, 2800);
    },
    discard: function (t) {
        noiseAt(t, 0.05, 0.17, 1500);
        toneAt(t, 420, 0.09, 'triangle', 0.10);
    },
    peng: function (t) {
        toneAt(t, 660, 0.10, 'square', 0.10);
        toneAt(t + 0.10, 880, 0.13, 'square', 0.10);
        noiseAt(t, 0.05, 0.09, 2200);
    },
    chi: function (t) {
        toneAt(t, 523.25, 0.10, 'triangle', 0.11);
        toneAt(t + 0.10, 659.25, 0.10, 'triangle', 0.11);
        toneAt(t + 0.20, 783.99, 0.16, 'triangle', 0.11);
    },
    gang: function (t) {
        toneAt(t, 196, 0.14, 'sawtooth', 0.12);
        toneAt(t + 0.13, 196, 0.14, 'sawtooth', 0.12);
        toneAt(t + 0.26, 146.83, 0.26, 'sawtooth', 0.13);
        noiseAt(t + 0.26, 0.14, 0.12, 800);
    },
    niu: function (t) {
        toneAt(t, 300, 0.34, 'triangle', 0.12, 760);
        noiseAt(t + 0.30, 0.06, 0.08, 2600);
    },
    ting: function (t) {
        toneAt(t, 880, 0.12, 'sine', 0.10);
        toneAt(t + 0.13, 659.25, 0.22, 'sine', 0.10);
    },
    hu: function (t) {
        var list = [523.25, 587.33, 659.25, 783.99, 880];
        for (var index = 0; index < list.length; index++) {
            toneAt(t + index * 0.09, list[index], 0.22, 'triangle', 0.10);
        }
        toneAt(t + 0.46, 1046.5, 0.42, 'triangle', 0.09);
        toneAt(t + 0.46, 523.25, 0.42, 'sine', 0.07);
    },
    huang: function (t) {
        toneAt(t, 440, 0.18, 'sine', 0.10);
        toneAt(t + 0.18, 349.23, 0.30, 'sine', 0.10);
    },
    tick: function (t) {
        toneAt(t, 1500, 0.04, 'square', 0.045);
    },
    warn: function (t) {
        toneAt(t, 1200, 0.07, 'square', 0.085);
        toneAt(t + 0.11, 1200, 0.07, 'square', 0.085);
    },
    urge: function (t) {
        toneAt(t, 700, 0.10, 'square', 0.10);
        toneAt(t + 0.14, 700, 0.10, 'square', 0.10);
    }
};

/**
 * 要开口的六下：碰、吃、杠、扭、听、胡。
 *
 * <p>priority 只在同一瞬间抢话时用：一炮多响、杠上开花这种连着来的时候，
 * 「胡了」不能被后面跟上的「碰」顶掉，所以数字大的先落地。
 *
 * <p>都归「动作播报」那一路滑杆管（存档里还是 sfx 这个键），
 * 跟「催促说话」分开：嫌催促啰嗦可以把那一路拉到底，别把碰杠胡也一起关了。
 *
 * <p>这里的 text 只是没轮到俏皮话时的说法，真正喊什么由 banter.js 决定。
 */
var ACTIONS = {
    peng: {text: '碰', priority: 2},
    chi: {text: '吃', priority: 2},
    gang: {text: '杠', priority: 3},
    niu: {text: '扭', priority: 2},
    ting: {text: '听牌了', priority: 2},
    hu: {text: '胡了', priority: 4}
};

/**
 * 最多排这么多句等着说。
 *
 * <p>四家连着出牌时，声音本来就追不上手速：排两三轮还能跟上牌桌，
 * 再多就变成「听到的牌」跟「屏幕上的牌」差出一大截，反倒让人错乱。
 */
var SAY_QUEUE_MAX = 6;

/**
 * 喊一声动作的字。
 *
 * <p>朗读是排队的，不能像音效那样叠着响：一炮多响三声「胡了」会一路拖到下回合。
 * 所以每次都先掐掉正在说的，只让最新这一句落地；唯一例外是刚喊过「胡了」，
 * 紧接着的「碰」「吃」就让它 700 毫秒，免得胡牌那声被别的动作截断。
 *
 * <p>碰、吃每回合都可能来一次，偶尔换成语料里的一句俏皮话；杠、胡、荒庄这种
 * 大动作一定开口（见 banter.js 的 {@code banterForAction}）。
 *
 * @param name    SFX / ACTIONS 里的名字
 * @param action  {@link ACTIONS} 里的一项
 * @param speaker 说话人昵称，电脑牌搭子会换成自己那副嗓子；不传就是自己的音色
 * @returns {boolean} 是否已经交给系统朗读；false 只意味着没念成，音效由调用方照放
 */
function speakAction(name, action, speaker) {
    var text = banterForAction(name) || action.text;
    // 语速放到正常人说话的位置、音高压低一点：合成腔最刺耳的就是又尖又快，
    // 原来 1.15 倍速 + 1.12 音高，念出来像导航在报路，不像牌桌上有人开口
    // 真人碰杠时没有昵称可传，借第四副嗓子（妞妞）：语音包里只有电脑的录音，
    // 传空串就只能干念系统合成腔，跟桌上另外三个人的音色对不上
    var who = speaker || playerClipSpeaker();
    var opts = {rate: 1.04, pitch: 0.96};
    var spec = voiceSpec(who);
    if (spec) {
        // 电脑自己的嗓子：音色按人设挑，角色（语速音高）也换成它的
        opts.tone = spec.tone;
        opts.voice = spec.voice;
    }
    opts.speaker = who;
    return speak(text, action.priority, opts, trackLevel('sfx'));
}

/**
 * 放一个牌桌动静：碰吃杠扭胡先响再喊字，其余照旧放音效；同名短时间只响一次。
 *
 * <p>去重是必需的：本人点「碰」时按钮会响一次，等日志回来又会响一次，
 * 不去重就变成「碰碰」；而对手出的牌只能靠日志，所以两条路都得留着。
 *
 * <p>合成音和喊字现在是**各响各的**，不再「能说话就不响音效」：系统朗读经常是
 * 假成功——`speak()` 不报错、不出声，队列还堵着，一路哑到底，胡牌那声就跟着没了。
 * 音效走的是 WebAudio，不看任何人脸色，所以留着它当底，念字叠在上面。
 *
 * @param name    SFX / ACTIONS 里的名字
 * @param gapMs   同名音效的最小间隔（毫秒）
 * @param speaker 说话人昵称，传了就用那副嗓子喊（电脑牌搭子）；按钮触发的不传
 */
function playSfx(name, gapMs, speaker) {
    if (!soundOn('sfx')) {
        return;
    }
    var now = Date.now();
    var gap = gapMs || 260;
    if (SoundBox.lastSfx[name] && now - SoundBox.lastSfx[name] < gap) {
        return;
    }
    var action = ACTIONS[name];
    if (action) {
        SoundBox.lastSfx[name] = now;
        speakAction(name, action, speaker);
    }
    var fn = SFX[name];
    if (!fn) {
        return;
    }
    var ctx = audioCtx();
    if (!ctx) {
        return;
    }
    if (ctx.state === 'suspended') {
        ctx.resume();
    }
    SoundBox.lastSfx[name] = now;
    fn(ctx.currentTime + 0.01);
}

/**
 * 排下一轮背景音乐：四小节的旋律、低音、鼓点一次全排出去。
 *
 * <p>一次排完整轮再挂一个定时器，比一小节一个定时器稳：浏览器把定时器
 * 拖个几十毫秒，整轮的音也不会散架。定时器比一轮短 80 毫秒，让 Web Audio
 * 的时间轴接得上，循环处听不出断口。
 *
 * <p>所有音都进 musicBus，跟碰杠胡、报牌那些走 sfxBus 的声音互不干扰，
 * 两边各由自己的滑杆管，谁也不会把谁压掉。
 */
function scheduleBar() {
    if (!SoundBox.bgmOn || !SoundBox.ctx) {
        return;
    }
    var t0 = SoundBox.ctx.currentTime + 0.06;
    var step = BGM_STEP;
    for (var bar = 0; bar < BGM_MELODY.length; bar++) {
        var notes = BGM_MELODY[bar];
        var base = t0 + bar * 8 * step;
        for (var index = 0; index < notes.length; index++) {
            if (!notes[index]) {
                continue;
            }
            var when = base + index * step;
            toneAt(when, notes[index], step * 0.9, 'triangle', 0.048, 0, SoundBox.musicBus);
            // 高八度垫一层很轻的正弦，像八音盒的泛音，单音才不至于发干
            toneAt(when, notes[index] * 2, step * 0.45, 'sine', 0.012, 0, SoundBox.musicBus);
        }
        // 低音：头拍和第三拍各一下，把节拍撑住
        toneAt(base, BGM_BASS[bar], step * 1.7, 'sine', 0.075, 0, SoundBox.musicBus);
        toneAt(base + 4 * step, BGM_BASS[bar], step * 1.7, 'sine', 0.068, 0, SoundBox.musicBus);
        // 鼓：一三拍低鼓、二四拍沙锤，就是「嘭-恰-嘭-恰」
        for (var seatIndex = 0; seatIndex < 4; seatIndex++) {
            var beat = base + seatIndex * 2 * step;
            if (seatIndex % 2 === 0) {
                toneAt(beat, 150, 0.11, 'sine', 0.085, 55, SoundBox.musicBus);
            } else {
                noiseAt(beat, 0.06, 0.028, 2600, SoundBox.musicBus);
            }
        }
    }
    SoundBox.musicTimer = setTimeout(scheduleBar, BGM_MELODY.length * 8 * step * 1000 - 80);
}

/**
 * 开始放背景音乐（页面一启动就调，之后一直放着；重复调用无副作用）。
 *
 * <p>浏览器不许没被摸过就出声，所以第一次多半是「记下想放、等手势」：
 * {@link unlockAudio} 在玩家第一次点下去时会回头接上。
 */
function startBgm() {
    if (!soundOn('music')) {
        return;
    }
    SoundBox.wantBgm = true;
    var ctx = audioCtx();
    if (!ctx) {
        return;
    }
    if (ctx.state === 'suspended') {
        // 还没被玩家摸过（或者刚从后台回来，浏览器把声卡收了）：
        // 先记着要放，等 resume() 真的成功再排程。
        // 这里不能同步调 unlockAudio：它会回头调 startBgm，而 resume 是异步的，
        // 同步互配异步就成了死循环，所以只能在 then 里重来一次。
        if (ctx.resume) {
            var resumePromise = ctx.resume();
            if (resumePromise && resumePromise.then) {
                resumePromise.then(function () {
                    if (SoundBox.wantBgm && SoundBox.ctx && SoundBox.ctx.state !== 'suspended') {
                        startBgm();
                    }
                }, function () {
                    // resume 被拒（没手势）：等下次点击，unlockAudio 会再接上
                });
            }
        }
        return;
    }
    if (SoundBox.bgmOn) {
        return;
    }
    SoundBox.bgmOn = true;
    // 优先放现成的曲子；没有文件或者放不了，才走下面代码合成的兜底曲
    if (playBgmFile()) {
        return;
    }
    SoundBox.musicBus.gain.setValueAtTime(MUSIC_TRIM * trackLevel('music'), ctx.currentTime);
    scheduleBar();
}

/**
 * 曲子文件该用多大音量：跟着音乐滑杆走，再乘一道响度补偿。
 *
 * @returns {number} 0~1
 */
function bgmFileLevel() {
    return Math.max(0, Math.min(1, BGM_FILE_TRIM * trackLevel('music')));
}

/**
 * 放曲子文件（{@link BGM_FILE}），一直循环。
 *
 * <p>只在 {@link startBgm} 里调。文件放不了（本地被删了、浏览器不认这个编码）
 * 就把 {@code bgmBroken} 记上，之后一律走合成曲，免得每次进牌桌都白试一遍。
 * 被浏览器的自动播放策略拦下不算放不了：那时候把手势解锁的机会留到下一次。
 *
 * @returns {boolean} 曲子接手了返回 true；没有文件/放不了返回 false，由调用方兜底
 */
function playBgmFile() {
    if (SoundBox.bgmBroken) {
        return false;
    }
    if (SoundBox.bgmAudio) {
        // 之前停过（切到后台、音乐拉到 0）：接着放就是了，不用重新加载
        SoundBox.bgmAudio.volume = bgmFileLevel();
        resumeBgmFile();
        return true;
    }
    var bgmAudio;
    try {
        bgmAudio = new Audio(BGM_FILE);
    } catch (e) {
        SoundBox.bgmBroken = true;
        return false;
    }
    // 循环播放：一曲放完从头接上，牌桌上一坐一下午也不会没声
    bgmAudio.loop = true;
    bgmAudio.preload = 'auto';
    bgmAudio.volume = bgmFileLevel();
    bgmAudio.addEventListener('error', function () {
        // 文件不在、或者这个浏览器解不了：改用合成曲，并把这条路记死
        SoundBox.bgmBroken = true;
        SoundBox.bgmAudio = null;
        SoundBox.bgmOn = false;
        if (SoundBox.wantBgm) {
            startBgm();
        }
    });
    SoundBox.bgmAudio = bgmAudio;
    try {
        var playPromise = bgmAudio.play();
        if (playPromise && playPromise.catch) {
            playPromise.catch(function () {
                // 自动播放被拦（还没人点过页面）：不算坏，等解锁那次再来
                SoundBox.bgmAudio = null;
                SoundBox.bgmOn = false;
            });
        }
    } catch (e) {
        SoundBox.bgmAudio = null;
        SoundBox.bgmBroken = true;
        return false;
    }
    return true;
}

/**
 * 接着放已经停下的曲子（不重新加载）。
 *
 * <p>自动播放策略可能拒绝恢复，那就把播放器留着，下一轮 startBgm 再试。
 */
function resumeBgmFile() {
    var bgmAudio = SoundBox.bgmAudio;
    if (!bgmAudio) {
        return;
    }
    try {
        var playPromise = bgmAudio.play();
        if (playPromise && playPromise.catch) {
            playPromise.catch(function () {
                // 没手势，等下次
            });
        }
    } catch (e) {
        SoundBox.bgmAudio = null;
        SoundBox.bgmOn = false;
    }
}

/**
 * 停背景音乐。
 *
 * @param keepWant true 表示「玩家还想听，只是先停一下」（比如切到后台），
 *                 回来时自动接上；false 表示真的关掉
 */
function stopBgm(keepWant) {
    SoundBox.wantBgm = keepWant === true;
    if (!SoundBox.bgmOn) {
        return;
    }
    SoundBox.bgmOn = false;
    if (SoundBox.musicTimer) {
        clearTimeout(SoundBox.musicTimer);
        SoundBox.musicTimer = null;
    }
    // 曲子文件：只是暂停，播放器留着，切回来能接着放
    if (SoundBox.bgmAudio) {
        try {
            SoundBox.bgmAudio.pause();
        } catch (e) {
            // 老 WebView 暂停一个还没加载完的元素会抛，忽略
        }
    }
    if (SoundBox.musicBus && SoundBox.ctx) {
        SoundBox.musicBus.gain.cancelScheduledValues(SoundBox.ctx.currentTime);
        SoundBox.musicBus.gain.setValueAtTime(0.0001, SoundBox.ctx.currentTime);
    }
}

/**
 * 从音色列表里挑一个中文的。
 *
 * @param list speechSynthesis.getVoices() 的结果
 * @returns {SpeechSynthesisVoice|null} 挑不到给 null
 */
function zhVoiceFrom(list) {
    if (!list) {
        return null;
    }
    for (var index = 0; index < list.length; index++) {
        if (/^zh/i.test(list[index].lang || '')) {
            return list[index];
        }
    }
    return null;
}

/**
 * 探一下系统有没有中文音色。
 *
 * <p>getVoices() 头一次多半是空的（异步加载），空列表不能当成「没有」；
 * 等 voiceschanged 再探一次。探明是「没有」之后，喊牌就干脆退回敲桌声，
 * 免得交一句中文给英文音色，念出来谁也听不懂。
 */
function detectZhVoice() {
    if (SoundBox.ttsBroken) {
        // 已经报过错的环境，别被 voiceschanged 又把开关拨回去
        SoundBox.zhVoice = false;
        return;
    }
    if (!window.speechSynthesis || !window.speechSynthesis.getVoices) {
        SoundBox.zhVoice = false;
        return;
    }
    var list;
    try {
        list = window.speechSynthesis.getVoices() || [];
    } catch (e) {
        list = [];
    }
    if (!list.length) {
        return;
    }
    SoundBox.zhVoice = !!zhVoiceFrom(list);
}

/**
 * 读「朗读音色 + 出牌报牌」这两项设置。
 *
 * <p>存档坏了（不是对象、值认不出）就当没设过，回默认值，别让一个脏字段
 * 把整块面板卡成空白。
 *
 * @returns {{name: string, mode: string, tone: string}} name 是音色名，
 *          空串表示跟随系统；tone 是角色键，见 {@link VOICE_TONES}
 */
function readVoiceSettings() {
    var saved = readStore(VOICE_KEY) || {};
    var name = typeof saved.name === 'string' ? saved.name : '';
    // 默认每张都念：出牌报牌是牌桌上最基本的声音，缺了就打不明白
    var mode = REPORT_MODES.indexOf(saved.mode) >= 0 ? saved.mode : 'all';
    var tone = 'plain';
    for (var index = 0; index < VOICE_TONES.length; index++) {
        if (VOICE_TONES[index].key === saved.tone) {
            tone = saved.tone;
        }
    }
    return {name: name, mode: mode, tone: tone};
}

/**
 * 存「朗读音色 + 出牌报牌 + 音色角色」，改哪项传哪项。
 *
 * @param patch 例如 {mode: 'all'} / {tone: 'deep'}
 */
function saveVoiceSettings(patch) {
    var next = readVoiceSettings();
    if (patch && typeof patch.name === 'string') {
        next.name = patch.name;
    }
    if (patch && REPORT_MODES.indexOf(patch.mode) >= 0) {
        next.mode = patch.mode;
    }
    if (patch && toneOf(patch.tone).key === patch.tone) {
        next.tone = patch.tone;
    }
    writeStore(VOICE_KEY, next);
    applyVoiceSettings();
}

/** 把存档里的音色、角色和报牌档位推进 SoundBox，供朗读时取用 */
function applyVoiceSettings() {
    var voiceSettings = readVoiceSettings();
    SoundBox.voiceName = voiceSettings.name;
    SoundBox.reportMode = voiceSettings.mode;
    SoundBox.voiceTone = voiceSettings.tone;
}

/**
 * 按角色键取一条角色；认不出的键退回「原声」。
 *
 * @param key 角色键，不传就用当前选中的
 * @returns {{key: string, label: string, rate: number, pitch: number}}
 */
function toneOf(key) {
    var want = key || SoundBox.voiceTone;
    for (var index = 0; index < VOICE_TONES.length; index++) {
        if (VOICE_TONES[index].key === want) {
            return VOICE_TONES[index];
        }
    }
    return VOICE_TONES[0];
}

/**
 * 按昵称找人设。
 *
 * @param name 服务端给的玩家昵称
 * @returns {Object|null} {@link AI_PERSONAS} 里的一项；真人或认不出的名字给 null
 */
function aiPersona(name) {
    var want = String(name || '');
    if (!want) {
        return null;
    }
    for (var index = 0; index < AI_PERSONAS.length; index++) {
        if (AI_PERSONAS[index].name === want) {
            return AI_PERSONAS[index];
        }
    }
    return null;
}

/**
 * 按昵称取人设，连玩家自己借的那副嗓子一起认。
 *
 * <p>{@link aiPersona} 只管三台电脑（判断「这句是谁说的」用它，玩家不能算电脑），
 * 查录音和变调参数得把第四个人设也认上，否则玩家报牌就只能干念或者没声。
 *
 * @param name 昵称
 * @returns {Object|null} 带 pack / rate 的人设；认不出给 null
 */
function personaOf(name) {
    var want = String(name || '');
    if (!want) {
        return null;
    }
    if (typeof SELF_PERSONA !== 'undefined' && SELF_PERSONA && SELF_PERSONA.name === want) {
        return SELF_PERSONA;
    }
    var value = aiPersona(want);
    if (value) {
        return value;
    }
    // 电脑被踢掉再补回来时，服务端会退回「电脑N」这种老名字（见 Room.aiNickname），
    // 语音包里没有这副嗓子，查不到就只剩系统朗读——机器上没装中文引擎的话，
    // 这一家从头到尾一声不吭。按名字末尾的数字稳定地借一副，至少还是一桌四个人在说话
    var matched = /^电脑(\d+)$/.exec(want);
    if (matched) {
        var personaIndex = (parseInt(matched[1], 10) || 1) - 1;
        return AI_PERSONAS[personaIndex % AI_PERSONAS.length];
    }
    return null;
}

/**
 * 给人设挑一个中文语音包。
 *
 * <p>先按性别找，找不到就返回空串——空串表示这句走默认音色，反正角色
 * （语速音高）还在，三个人听着也不会变成同一个声音。
 *
 * @param sex '男' / '女'
 * @returns {string} 语音包名；没有对口性别的给空串
 */
function voiceNameForSex(sex) {
    if (!sex) {
        return '';
    }
    var zh = listZhVoices();
    for (var index = 0; index < zh.length; index++) {
        if (zh[index].sex === sex) {
            return zh[index].name;
        }
    }
    return '';
}

/**
 * 查出某个说话人该用的嗓子。
 *
 * <p>认的是「这一桌的四个人」：三台电脑加上玩家自己借的那副嗓子（{@link SELF_PERSONA}）。
 * 都查不到的（联机时别人的昵称）返回 null，照旧用面板里挑的音色。
 *
 * <p>这条只在没有录音的时候才走得到（新加的台词、行话还没配音）——
 * 有录音时直接放录音再变速变调，不听系统音色。
 *
 * @param speaker 说话人昵称，例如「张大爷」
 * @returns {{tone: string, voice: string}|null}
 */
function voiceSpec(speaker) {
    var value = personaOf(speaker);
    return value ? {tone: value.tone, voice: voiceNameForSex(value.sex)} : null;
}

/**
 * 把一个数夹到区间里，给语速音高用。
 *
 * <p>角色的倍数叠在原有语速音高上以后可能越界：Web Speech 规定 rate 是
 * 0.1~10、pitch 是 0~2，越界的行为各浏览器不一样，宁可自己先夹住。
 *
 * @param v   原值
 * @param min 下限
 * @param max 上限
 * @returns {number}
 */
function clampNum(v, min, max) {
    return Math.max(min, Math.min(max, v));
}

/**
 * 挑一个音色：存档里选过的优先，没选就挑系统第一个中文的。
 *
 * <p>选过的那个如果系统里已经没了（换了台机器、卸载了语音包），
 * 自动退回「第一个中文音色」，不让朗读直接哑掉。
 *
 * @returns {SpeechSynthesisVoice|null}
 */
function pickVoice() {
    var synth = window.speechSynthesis;
    if (!synth || !synth.getVoices) {
        return null;
    }
    var list;
    try {
        list = synth.getVoices() || [];
    } catch (e) {
        return null;
    }
    var want = SoundBox.voiceName;
    if (want) {
        for (var index = 0; index < list.length; index++) {
            if (list[index].name === want) {
                return list[index];
            }
        }
    }
    return zhVoiceFrom(list);
}

/**
 * 按名字取语音包，给「某个说话人指定嗓子」用。
 *
 * @param name 语音包名
 * @returns {SpeechSynthesisVoice|null} 系统里没这个包给 null
 */
function voiceByName(name) {
    if (!name) {
        return null;
    }
    var synth = window.speechSynthesis;
    if (!synth || !synth.getVoices) {
        return null;
    }
    var list;
    try {
        list = synth.getVoices() || [];
    } catch (e) {
        return null;
    }
    for (var index = 0; index < list.length; index++) {
        if (list[index].name === name) {
            return list[index];
        }
    }
    return null;
}

/**
 * 猜一个音色是男是女。
 *
 * <p>浏览器不给这个信息，只能照名字猜：微软那套是 Kangkang / Yunxi / Yunyang
 * 之类男声、Huihui / Yaoyao / Xiaoxiao 之类女声，别的引擎多半带 Male / Female。
 * 猜不出就给空串，面板上什么都不标，绝不硬贴标签。
 *
 * @param name 音色名
 * @returns {string} '男' / '女' / ''
 */
function voiceSex(name) {
    var value = String(name || '');
    if (/female|woman|女/i.test(value)) {
        return '女';
    }
    if (/male|man|男/i.test(value)) {
        return '男';
    }
    if (/kangkang|yunxi|yunyang|yunjian|yunfeng|yunhao|yunye|liang|zhiwei/i.test(value)) {
        return '男';
    }
    if (/huihui|yaoyao|xiaoxiao|xiaoyi|yunxia|yunning|lili|meijia/i.test(value)) {
        return '女';
    }
    return '';
}

/**
 * 列出所有中文音色，给设置面板做下拉。
 *
 * @returns {Array} 每项 {name, lang, sex}
 */
function listZhVoices() {
    return listVoices(function (v) {
        return /^zh/i.test(v.lang || '');
    });
}

/**
 * 按条件筛音色。
 *
 * @param keep 判断函数，收到 getVoices() 的一项
 * @returns {Array} 每项 {name, lang, sex}
 */
function listVoices(keep) {
    var synth = window.speechSynthesis;
    if (!synth || !synth.getVoices) {
        return [];
    }
    var out = [];
    var list;
    try {
        list = synth.getVoices() || [];
    } catch (e) {
        return out;
    }
    for (var index = 0; index < list.length; index++) {
        if (keep(list[index])) {
            out.push({name: list[index].name, lang: list[index].lang || '', sex: voiceSex(list[index].name)});
        }
    }
    return out;
}

/**
 * 面板里真正要列的音色。
 *
 * <p>中文的优先；一个中文音色都没有的时候（安卓上没装中文 TTS 引擎很常见），
 * 干脆把系统里所有音色都列出来——念中文会含糊，但总比下拉里只有「跟随系统」、
 * 让人以为功能坏了强。挑完照样会念一句，好不好听当场就知道。
 *
 * @returns {Array} 每项 {name, lang, sex}
 */
function listVoicesForPicker() {
    var zh = listZhVoices();
    return zh.length ? zh : listVoices(function () {
        return true;
    });
}

/* ---------------- 语音包：预生成的录音 ---------------- */

/**
 * 正在放的那段录音、它的优先级和开始时间（规矩跟系统朗读一样：一次一张嘴）。
 *
 * <p>{@code onStop} 是这一句的收尾回调。被 {@link stopVoiceClip} 掐掉时也得把它
 * 交出去，否则排队等它的下一句永远等不到，听感就是「念着念着没人说话了」。
 */
var VoiceClip = {audio: null, priority: 0, at: 0, onStop: null};

/**
 * 查某人设说的某句话有没有现成的录音。
 *
 * <p>索引来自 {@code js/core/voice-pack.js}（由 D:\tts\gen_voice_pack.py 生成），
 * 按「台词原文」查表：文案改了，索引里自然没这一条，就自动回落系统朗读，
 * 不会出现「字幕写着八万、录音说的是三条」。
 *
 * @param speaker 说话人昵称
 * @param text    要说的话
 * @returns {string} 音频地址；没这份录音给空串
 */
function voiceClipUrl(speaker, text) {
    var value = personaOf(speaker);
    if (!value || !text) {
        return '';
    }
    // 认的是「借哪副嗓子」（pack），不是人设名字：语音包只有三副嗓子，
    // 四个人是「三副嗓子 + 不同的播放速率」凑出来的，靠变速变调分开
    var which = value.pack || value.name;
    var pack = window.VOICE_PACK;
    var entry = pack ? pack[which] : null;
    var file = entry && entry.clips ? entry.clips[text] : '';
    if (file) {
        return 'voices/' + entry.dir + '/' + file;
    }
    // 口诀另有一套（js/core/deal-voice.js）：整句只有合计那半截录了音，
    // 两把骰子的点数是一条一条录的，见 {@link dealClipUrl}
    var dv = window.DEAL_VOICES && window.DEAL_VOICES[which];
    return dv ? dealClipUrl(dv, text) : '';
}

/**
 * 口诀录音怎么查。
 *
 * <p>整句有就整句（「十一，三把干」）；整句没录就挑一条落在句尾、最长的
 * （「六五十一，三把干」→「十一，三把干」）；最后一个字都对不上时按单个数字查，
 * 两把点数就是这么拼起来的（「六」「五」）。都对不上给空串，回落系统朗读。
 *
 * @param dv   某个人设的口诀索引（DEAL_VOICES 里的一项）
 * @param text 要说的话
 * @returns {string} 音频地址；没有就给空串
 */
function dealClipUrl(dv, text) {
    var file = dv.clips ? dv.clips[text] : '';
    if (!file) {
        file = tailClip(dv.clips || {}, text);
    }
    if (!file && dv.digits) {
        file = dv.digits[text] || '';
    }
    return file ? 'voices/' + dv.dir + '/' + file : '';
}

/**
 * 挑一条落在句尾、最长的录音。
 *
 * <p>整句里前面挂着的两把点数录不全，能对上的只有后半截。
 *
 * @param clips 台词 → 文件名
 * @param text  整句
 * @returns {string} 文件名；挑不出给空串
 */
function tailClip(clips, text) {
    var best = '';
    for (var key in clips) {
        if (!Object.prototype.hasOwnProperty.call(clips, key) || key.length <= best.length) {
            continue;
        }
        if (text.length >= key.length && text.slice(text.length - key.length) === key) {
            best = key;
        }
    }
    return best ? clips[best] : '';
}

/**
 * 掐掉正在放的录音。
 *
 * <p>切后台、把音量拉到 0、或者换成系统朗读时都要先闭嘴，</p>
 */
function stopVoiceClip() {
    var audio = VoiceClip.audio;
    var kill = VoiceClip.onStop;
    VoiceClip.audio = null;
    VoiceClip.priority = 0;
    VoiceClip.onStop = null;
    if (!audio) {
        return;
    }
    try {
        audio.pause();
    } catch (e) {
        // 老 WebView 暂停一个没加载完的元素会抛，忽略
    }
    releaseClip(audio);
    // 掐掉的那句也得算「说完了」：队伍正等着它的回调，不交出去就永远停在这句上，
    // 后面的牌一张都不念。以前这里直接返回，断声就是这么来的
    if (kill) {
        kill();
    }
}

/**
 * 把一段放完（或者被掐掉）的录音归还给浏览器。
 *
 * <p>牌桌上一局要说上百句，每句都是一个新建的 `Audio`。如果只是把它丢给垃圾回收，
 * 元素仍挂着解码器和缓冲区——攒到几百个以后，新创建的元素 `play()` 会假成功
 * （Promise resolve 但没有声音），听起来就是「打着打着没人说话了」。
 *
 * <p>清 src 再 load，是让浏览器把这副解码器还回去的标准做法；老 WebView 上
 * 这一步可能抛异常，吞掉即可，不影响已经放完的那句。
 *
 * @param a 要归还的音频元素
 */
function releaseClip(a) {
    if (!a) {
        return;
    }
    try {
        a.onended = null;
        a.onerror = null;
        a.onloadedmetadata = null;
        a.removeAttribute('src');
        a.load();
    } catch (e) {
        // 个别 WebView 对没有 src 的元素 load() 会抛，忽略
    }
}

/**
 * 真人报牌借谁的嗓子。
 *
 * <p>语音包里只有三个电脑牌搭子的录音，真人没有自己的录音；系统朗读在有些机器上
 * 又不一定有中文引擎（没有的时候整句就没了）。所以真人出牌也拿一副现成的嗓子
 * 念牌名——至少「谁打了什么都听得见」，比按牌名念到一半哑掉强。
 *
 * <p>固定借第四副嗓子（{@link SELF_PERSONA}）：三台电脑已经占了老头、小孩、老太太，
 * 自己再用其中一副，一桌就有两个人听起来一样了。
 *
 * @returns {string} 借来的那副嗓子的名字；拿不到就给空串
 */
function playerClipSpeaker() {
    return (typeof SELF_PERSONA !== 'undefined' && SELF_PERSONA && SELF_PERSONA.name) || '';
}

/**
 * 把人设的说话快慢套到录音上。
 *
 * <p>同一副嗓子要分给四种人：关掉「保持音高」再动 {@code playbackRate}，
 * 音高和语速一起变——压低放慢是老头，抬高加快是小孩。
 * 老内核不认 preservingPitch 就只变语速，至少还听得出快慢不同。
 *
 * @param a       正在放的音频元素
 * @param speaker 说话人昵称
 * @param noTune  不改速：口诀点数是一条一条拼起来的，录音本来就录得慢，
 *                再按人设降速就糊了（安卓 WebView 降速是直接重采样，音高和齿音一起掉）
 */
function applyPersonaTune(a, speaker, noTune) {
    var value = personaOf(speaker);
    if (!a || noTune || !value || !value.rate || value.rate === 1) {
        return;
    }
    try {
        a.playbackRate = value.rate;
        a.preservesPitch = false;
        a.mozPreservesPitch = false;
        a.webkitPreservesPitch = false;
    } catch (e) {
        // 设不了就按原速放，别为了变声把这句话整个吞掉
    }
}

/**
 * 放一段语音包。
 *
 * <p>只在 {@link pumpSay} 里调用：排到这一句才放，放完了由 done 把话让给下一句。
 * 录音是离线文件，不碰系统 TTS 引擎——没装中文语音引擎的机器上也照样有人声，
 * 而且就是生成好的那三副嗓子（再按人设变速变调分出四种人，见 {@link applyPersonaTune}）。
 *
 * @param speaker  说话人昵称
 * @param text     要说的话
 * @param priority 这一句的优先级
 * @param level    音量 0~1，跟着声音设置里的那一路走
 * @param done     放完（或者放不出来）之后调一次，用来接着放下一条
 * @param noTune   这一句不按人设变速（口诀用，见 {@link applyPersonaTune}）
 * @returns {boolean} 是否已经处理（播了）；false 表示没有这份录音
 */
function playVoiceClip(speaker, text, priority, level, done, noTune) {
    var url = voiceClipUrl(speaker, text);
    if (!url) {
        return false;
    }
    var lv = priority || 0;
    var now = Date.now();
    var sfxAudio;
    try {
        sfxAudio = new Audio(url);
    } catch (e) {
        return false;
    }
    // 上一句理论上已经放完了（队列一句接一句）。万一它还挂着，这里静默释放就行：
    // 不能走 stopVoiceClip —— 那会把上一句的收尾也触发掉，跟当前这一句撞在一起
    var prev = VoiceClip.audio;
    VoiceClip.audio = null;
    VoiceClip.onStop = null;
    if (prev) {
        try {
            prev.pause();
        } catch (e) {
            // 同上，老内核暂停未加载完的元素会抛
        }
        releaseClip(prev);
    }
    sfxAudio.volume = level === undefined ? 1 : Math.max(0, Math.min(1, level));
    applyPersonaTune(sfxAudio, speaker, noTune);
    VoiceClip.audio = sfxAudio;
    VoiceClip.priority = lv;
    VoiceClip.at = now;
    // 让 speak/stopSpeech 那套「有没有人在说话」的判断把录音也算进去
    SoundBox.speaking = true;
    SoundBox.speechPriority = lv;
    SoundBox.speechAt = now;
    var watchdog = null;
    // 放完（或被掐掉）就把话让给下一句：录音和朗读共用一条队，见 pumpSay
    var finished = function () {
        clearTimeout(watchdog);
        if (VoiceClip.audio === sfxAudio) {
            VoiceClip.audio = null;
            VoiceClip.onStop = null;
            SoundBox.speaking = false;
        }
        releaseClip(sfxAudio);
        if (done) {
            done();
        }
    };
    // 被别处掐掉时，stopVoiceClip 靠这个回调把「说完了」交出去
    VoiceClip.onStop = finished;
    var armWatch = function (ms) {
        clearTimeout(watchdog);
        watchdog = setTimeout(finished, ms);
    };
    // 保险：录音卡住不动（网络断了、解码器抽风、播放被系统拦下）时，
    // 别让整条队堵死在这一句上——一堵，听感就是「念着念着没人说话了」
    armWatch(6000);
    sfxAudio.onended = finished;
    sfxAudio.onerror = finished;
    sfxAudio.onloadedmetadata = function () {
        // 知道真实时长了就按它算：长句别被提前掐断，短句别白等六秒
        if (sfxAudio.duration && isFinite(sfxAudio.duration)) {
            armWatch(Math.max(2000, sfxAudio.duration * 1500 + 1500));
        }
    };
    try {
        var playPromise = sfxAudio.play();
        // 新版浏览器 play() 返回 Promise，自动播放被拦时不能算「念过了」。
        // 安卓 WebView 里偶发被系统拦一下，直接跳过就是「一会有一会没有」——
        // 这里不再立刻放弃，而是等玩家下一次点屏幕补放一次，补不上才往下走
        if (playPromise && playPromise.catch) {
            playPromise.catch(function () {
                if (VoiceClip.audio !== sfxAudio) {
                    return;
                }
                var retry = function () {
                    document.removeEventListener('pointerdown', retry, true);
                    if (VoiceClip.audio !== sfxAudio) {
                        return;
                    }
                    try {
                        var p2 = sfxAudio.play();
                        if (p2 && p2.catch) {
                            p2.catch(finished);
                        }
                    } catch (e) {
                        finished();
                    }
                };
                document.addEventListener('pointerdown', retry, true);
                // 玩家一直不点就别一直等着：两秒后放过这一句，队列照常往下走
                setTimeout(function () {
                    document.removeEventListener('pointerdown', retry, true);
                    finished();
                }, 2000);
            });
        }
    } catch (e) {
        VoiceClip.audio = null;
        VoiceClip.onStop = null;
        SoundBox.speaking = false;
        return false;
    }
    return true;
}

/**
 * 排一句话，等着说出口。
 *
 * <p>牌桌上一回合可能连着好几声：这家报牌、下家碰、再下家出牌。以前的做法是
 * 「新的一句掐掉旧的一句」，听着利索，可被掐掉的那句就永远听不到了——出牌报牌
 * 每回合都有，这样一局下来缺失大半。现在改成排队：一句说完再说下一句，谁也不掐谁。
 *
 * <p>排的是先后，不是等待：胡、杠这类高优先级插到队首，报牌排在后面，但都在
 * 当前这句之后。插队也不打断正在说的那一声。
 *
 * <p>队列有上限：连着出牌时声音本来就追不上手速，堆太多只会让听到的牌跟屏幕上的
 * 牌差出老远。排满了就丢队尾那条最不要紧的，宁可少报一张。
 *
 * @param text     要说的话
 * @param priority 1 报牌/催促、2 碰吃扭、3 杠、4 胡，数字大的先开口
 * @param opts     可选 {rate, pitch}，喊牌比说话快一点、高一点；加上 {tone, voice}
 *                 就是「指定某个人说这句」（电脑牌搭子），不传就用面板里挑的音色；
 *                 给了 {speaker} 且语音包里有这句录音，就整句改用录音，
 *                 录音听的是人声不是合成腔，也不用管系统有没有中文引擎
 * @param level    这一句的音量 0~1，由对应那一路滑杆决定
 * @param urgent   试听这类必须马上听见的：清空队列、掐掉正在说的，插到最前面
 * @returns {boolean} 是否排上了；false 表示这句话根本说不出来，调用方该退回音效
 */
function speak(text, priority, opts, level, urgent) {
    var tune = opts || {};
    if (!text) {
        return false;
    }
    // 语音包里有这句录音就不用看系统朗读的脸色；没有录音才要求系统有中文引擎
    var hasClip = !!(tune.speaker && voiceClipUrl(tune.speaker, text));
    if (!hasClip) {
        if (!window.speechSynthesis || !window.SpeechSynthesisUtterance) {
            return false;
        }
        if (SoundBox.zhVoice === false) {
            // 探明了系统没有中文音色：别拿英文音色硬念中文，交给音效兜底
            return false;
        }
    }
    var item = {text: text, priority: priority || 0, tune: tune, level: level};
    if (urgent) {
        // 试听：此刻就想听见，不等前面那几句
        stopSpeech();
        SoundBox.sayQueue.push(item);
        pumpSay();
        return true;
    }
    var sayQueue = SoundBox.sayQueue;
    // 从队尾往前找第一个比自己优先级低的，插在它前面；同级之间保持先来后到
    var at = sayQueue.length;
    while (at > 0 && sayQueue[at - 1].priority < item.priority) {
        at--;
    }
    sayQueue.splice(at, 0, item);
    while (sayQueue.length > SAY_QUEUE_MAX) {
        // 排队满了丢最早的一句（优先丢最低优先级），保住刚打出来的这张牌。
        // 以前 q.pop() 丢的正是刚进来的这句：一局打到后面出牌快，队伍一直满，
        // 新打出的牌反而不念，听感就是「念牌一会有一会没有」
        var drop = 0;
        for (var index = 1; index < sayQueue.length - 1; index++) {
            if (sayQueue[index].priority < sayQueue[drop].priority) {
                drop = index;
            }
        }
        sayQueue.splice(drop, 1);
    }
    pumpSay();
    return true;
}

/**
 * 从头取一句说出来，说完自己叫下一句。
 *
 * <p>整个牌桌只有这一处开口，{@link speak} 只负责排队。录音和朗读都在这里分派：
 * 有录音就放录音，没有才交给 {@link utter}。
 *
 * <p>「说完了」靠回调：录音的 onended、朗读的 onend / onerror / 看门狗，最后都会
 * 走到同一个 done；用 fired 兜一下，免得同一句报两次把下一句顶掉。
 */
function pumpSay() {
    if (SoundBox.sayBusy) {
        // 上一句还在等「说完了」。录音的 onended 偶尔就是不回来（播放被系统拦下、
        // 解码器卡住、元素被回收），队伍就永远停在这一句上，听感正是「念着念着
        // 没人说话了」。一句台词最长也就七八秒，超时还没轮到下一句就当卡死，
        // 就地复位接着念——断了总比一直哑着强
        if (SoundBox.sayAt && Date.now() - SoundBox.sayAt > 7000) {
            SoundBox.sayAt = 0;
            SoundBox.sayBusy = false;
            SoundBox.speaking = false;
            // 卡在录音上：stopVoiceClip 会走 finished → done → pumpSay，下一句由那条路去放，
            // 自己直接返回，免得同一句被放两遍
            var hadClip = !!VoiceClip.audio;
            stopVoiceClip();
            if (!hadClip) {
                // 卡的是别的（系统朗读那边本来就没人给它收尾），自己接着往下走
                setTimeout(pumpSay, 0);
            }
            return;
        }
        return;
    }
    var sayQueue = SoundBox.sayQueue;
    if (!sayQueue.length) {
        return;
    }
    // 刚掐过话：Chrome 在 cancel 之后紧接着 speak 会把新的一句吞掉（而且之后整条
    // 队列都是哑的），隔一拍再开口绕开这个坑。试听、切页面之后最容易撞上
    var since = Date.now() - SoundBox.sayCancelAt;
    if (since < 90) {
        clearTimeout(SoundBox.speakTimer);
        SoundBox.speakTimer = setTimeout(pumpSay, 90 - since);
        return;
    }
    var shiftedItem = sayQueue.shift();
    SoundBox.sayBusy = true;
    // 这一句开口的时刻：卡死自愈拿它算「等了多久」（见函数开头）
    SoundBox.sayAt = Date.now();
    var fired = false;
    var done = function () {
        if (fired) {
            return;
        }
        fired = true;
        SoundBox.sayBusy = false;
        SoundBox.speaking = false;
        SoundBox.sayAt = 0;
        pumpSay();
    };
    // 电脑牌搭子有自己的录音，就放录音；没有这份录音才落到系统合成
    if (shiftedItem.tune && shiftedItem.tune.speaker && playVoiceClip(shiftedItem.tune.speaker, shiftedItem.text, shiftedItem.priority, shiftedItem.level, done, shiftedItem.tune.noTune)) {
        return;
    }
    utter(shiftedItem.text, shiftedItem.tune, shiftedItem.level, done);
}

/**
 * 真正交给系统去念一句。
 *
 * <p>和 {@link speak} 分开，是因为掐掉上一句之后要隔一拍才轮到这里。
 *
 * <p>挂了 onstart / onend / onerror 三个回调：一来 {@link speak} 靠 `speaking`
 * 判断该不该先 cancel，二来系统报错时能把 `zhVoice` 关掉，让后面全走合成音，
 * 不至于每句都往一个哑巴接口里塞。
 *
 * <p>还有个看门狗：安卓 WebView 和崩了的 Chrome 语音服务既不出声也不报错，
 * 只等 onstart 会一直等下去。1.5 秒还没开口就把队列清掉——**只清队，不禁用**，
 * 免得把首次加载慢的正常情况误判成坏掉。
 */
function utter(text, tune, level, done) {
    var synth = window.speechSynthesis;
    if (!synth) {
        // 没有朗读接口：这一句就算说完了，别把后面的句子堵在队列里
        if (done) {
            done();
        }
        return;
    }
    // 轮到系统朗读了，先把可能还在放的录音掐掉，免得两个人同时开口
    stopVoiceClip();
    try {
        var utterance = new SpeechSynthesisUtterance(text);
        // 指定了嗓子（电脑牌搭子）就用它，没指定才跟面板里挑的音色
        var value2 = voiceByName(tune.voice) || pickVoice();
        if (value2) {
            utterance.voice = value2;
        }
        utterance.lang = 'zh-CN';
        // 角色的语速音高是倍数：各处原来的快慢（喊牌比说话快）是基准，角色在上面缩放
        var tone = toneOf(tune.tone);
        utterance.rate = clampNum((tune.rate || 1.05) * tone.rate, 0.5, 2.5);
        utterance.pitch = clampNum((tune.pitch || 1.05) * tone.pitch, 0, 2);
        utterance.volume = level === undefined ? 1 : Math.max(0, Math.min(1, level));
        utterance.onstart = function () {
            SoundBox.speaking = true;
            SoundBox.speechAt = Date.now();
            clearTimeout(SoundBox.speakWatch);
        };
        utterance.onend = function () {
            SoundBox.speaking = false;
            if (SoundBox.utterNow === utterance) {
                SoundBox.utterNow = null;
            }
            // 这一句说完了，队列可以往下走了（见 pumpSay）
            if (done) {
                done();
            }
        };
        utterance.onerror = function (e) {
            SoundBox.speaking = false;
            if (SoundBox.utterNow === utterance) {
                SoundBox.utterNow = null;
            }
            // 被打断不是故障：换页、试听、把音量拉到 0 都会 cancel 掉正在说的那句，
            // 浏览器给被 cancel 的那句报的就是 interrupted（Chrome）或 canceled
            // （Safari、安卓 WebView）。要是也当故障处理，一次打断就把整页系统朗读
            // 判死，后面只靠朗读的句子（催牌、骰子口诀、真人自己报牌）就全哑了，
            // 玩家听到的就是「打着打着没人说话了」。
            var why = (e && e.error) || '';
            if (why === 'interrupted' || why === 'canceled') {
                if (done) {
                    done();
                }
                return;
            }
            // 真故障（没引擎、被系统关掉、合成失败）：后面的动作全走音效
            SoundBox.zhVoice = false;
            SoundBox.ttsBroken = true;
            if (done) {
                done();
            }
        };
        if (synth.speaking || synth.pending) {
            // 队列里还有上一句，先摘它的 onerror 再掐，顺序不能反：
            // 摘早了会把刚挂好的这一句一起摘掉
            muteUtter();
            SoundBox.sayCancelAt = Date.now();
            synth.cancel();
        }
        SoundBox.utterNow = utterance;
        synth.speak(utterance);
        clearTimeout(SoundBox.speakWatch);
        SoundBox.speakWatch = setTimeout(function () {
            if (!SoundBox.speaking) {
                SoundBox.speaking = false;
                muteUtter();
                try {
                    synth.cancel();
                } catch (e) {
                    // 个别 WebView 没初始化语音时 cancel 会抛，忽略
                }
                // 这一句压根没开口（引擎哑了、被系统掐了）：队列不能就停在这儿
                if (done) {
                    done();
                }
            }
        }, 1500);
    } catch (e) {
        SoundBox.zhVoice = false;
        SoundBox.ttsBroken = true;
        if (done) {
            done();
        }
    }
}

/** 闭嘴：切到后台、或者把播报关掉时用，别让人走了还在念 */
function stopSpeech() {
    SoundBox.speechPriority = 0;
    SoundBox.speechAt = 0;
    SoundBox.speaking = false;
    // 排着队的一起扔掉：人都走了，回来再听半分钟前的牌就没意思了
    SoundBox.sayQueue.length = 0;
    SoundBox.sayBusy = false;
    SoundBox.sayAt = 0;
    SoundBox.sayCancelAt = Date.now();
    clearTimeout(SoundBox.speakTimer);
    clearTimeout(SoundBox.speakWatch);
    stopVoiceClip();
    if (!window.speechSynthesis) {
        return;
    }
    // 同理：这里 cancel 也是主动掐话，别让被打断那句的 onerror 把引擎判死
    muteUtter();
    try {
        window.speechSynthesis.cancel();
    } catch (e) {
        // 个别 WebView 在没初始化语音时 cancel 会抛，忽略
    }
}

/**
 * 把自己正要掐掉的那句话从「会报错」的名单里摘出来。
 *
 * <p>浏览器对被打断的朗读一律走 onerror，错误名是 interrupted / canceled，
 * 跟真正的引擎故障（synthesis-failed、not-allowed）混在一起。主动 cancel 之前
 * 先把回调摘掉，{@link utter} 里就不必去猜这一声到底是谁打断的。
 *
 * <p>摘掉也能顺带解掉事件对闭包的引用，长局下来不至于攒一堆没人管的回调。
 */
function muteUtter() {
    var utterNow = SoundBox.utterNow;
    SoundBox.utterNow = null;
    if (utterNow) {
        utterNow.onerror = null;
    }
}

/** 催一句：优先说人话，实在说不了就「嘟嘟」两声 */
function urge() {
    if (!soundOn('voice')) {
        return;
    }
    var text = URGES[Math.floor(Math.random() * URGES.length)];
    if (speak(text, 1, {rate: 0.98, pitch: 0.95}, trackLevel('voice'))) {
        return;
    }
    var ctx = audioCtx();
    if (ctx) {
        SFX.urge(ctx.currentTime + 0.01);
    }
}

/**
 * 念骰子口诀：开局庄家冒在牌桌头顶的那个说话框。
 *
 * <p>牌桌上只看得见、听不着的一句话就是它——气泡里写着「六五十一，三把干」，
 * 却没声音。口诀是每局现算的（两把骰子的点数 + 顺口溜），预录不了，所以走朗读；
 * 庄家是电脑牌搭子时用他自己那副嗓子。
 *
 * <p>只念引号里那句口头话（两把得数 + 合计 + 口诀，见 dice.js 的 spokenDeal）。
 * 气泡下面那行是规则解释，书面语整段念出来像念说明书，留在屏幕上给眼睛看。
 *
 * <p>归「催促说话」那一路滑杆管：口诀也是人声，嫌啰嗦的把这一路拉到底，
 * 碰杠胡那些动作播报不受影响。
 *
 * @param text    口诀整句，例如「六五十一，三把干」
 * @param speaker 庄家昵称；真人坐庄不传，用玩家自己的音色
 * @returns {boolean} 是否交给了朗读
 */
function sayDealRhyme(text, speaker, dice) {
    if (!text || !soundOn('voice')) {
        return false;
    }
    // 真人坐庄没有名字可用，借玩家自己那副嗓子（跟报牌是同一副）。
    // 传空串的话录音查不到，口诀就只剩屏幕上那个气泡
    var who = speaker || playerClipSpeaker();
    var opts = {rate: 0.98, pitch: 0.95, speaker: who, noTune: true};
    var spec = voiceSpec(who);
    if (spec) {
        opts.tone = spec.tone;
        opts.voice = spec.voice;
    }
    var level = trackLevel('voice');
    // 一句一句排进同一条队列：先两把骰子的点数（「六」「五」），最后才是口诀。
    // 这里不能用 playVoiceClip 直接放——它一进去就 stopVoiceClip，
    // 刚开口的「六」当场被后面的「五」掐掉，只剩最后半句
    var parts = dealSpeakParts(dice, text);
    var ok = false;
    for (var index = 0; index < parts.length; index++) {
        if (speak(parts[index], 3, opts, level)) {
            ok = true;
        }
    }
    if (!ok) {
        // 系统朗读开不了口（安卓 WebView 多半没装中文 TTS）：敲一下桌面，
        // 至少有个「庄家开口了」的动静，不至于只剩一行字自己在屏幕上摆着
        playSfx('tick', 0);
    }
    return ok;
}

/**
 * 两把骰子的点数之间垫的那一小段空。
 *
 * <p>索引键就用顿号本身（deal-voice.js 的 {@code digits['、']}）：停顿也是一句要排队的话，
 * 只有这样它才能跟前后两段排在同一条队列里，不会插队也不会被掐。
 */
var DEAL_PAUSE = '、';

/**
 * 口诀拆成几句念：两把骰子的点数各一句，最后一句是口诀本身。
 *
 * <p>整句「六五十一，三把干」只有后半截录了音——合计那 21 种说法各一条（rNN.ogg）；
 * 前面的点数两把凑起来有 11×11 种，整句录不现实，所以点数一条一条拼（nNN.ogg）。
 * 三句用同一副嗓子、同一档音量排进同一条队列，听着仍是一个人一口气念下来的。
 *
 * @param {Array<string>} dice 两把骰子的点数念法（dice.js 的 cnNum：6 → 「六」）
 * @param {string} text 完整的一句口诀
 * @returns {Array<string>} 排着念的几句；dice 没给就只剩口诀那一句
 */
function dealSpeakParts(dice, text) {
    var nums = [];
    if (dice && dice.length) {
        for (var diceIndex = 0; diceIndex < dice.length; diceIndex++) {
            if (dice[diceIndex]) {
                nums.push(dice[diceIndex]);
            }
        }
    }
    // 两把都是单位数（「六五」）就紧挨着念；有一把是两位数（「十、七」）得垫一下，
    // 否则「十」+「七」听起来是「十七」，后面还接着「十五，抱着一头哭」，整句就串了
    var gap = false;
    for (var scanIndex = 0; scanIndex < nums.length; scanIndex++) {
        // 「十」「十一」「十二」都是两位数：单看字数是 1、2、2，「十」会被当成单位数，
        // 跟后面的 7 连读成「十七」，后面还接着「十五，抱着一头哭」，整句就串了
        if (nums[scanIndex].length > 1 || nums[scanIndex].charAt(0) === '十') {
            gap = true;
        }
    }
    var parts = [];
    for (var partIndex = 0; partIndex < nums.length; partIndex++) {
        if (gap && partIndex > 0) {
            parts.push(DEAL_PAUSE);
        }
        parts.push(nums[partIndex]);
    }
    // 数字和口诀之间也留一小段空，念的节奏才跟纸上那句「十、七，十五…」对得上
    if (gap && nums.length) {
        parts.push(DEAL_PAUSE);
    }
    // 整句是「两把点数 + 口诀」拼起来的（「六五十一，三把干」），点数已经单独念了，
    // 这里把开头那截剥掉，剩下的才是能查录音的口诀
    var rest = text || '';
    var stripped = 0;
    while (stripped < nums.length && rest.indexOf(nums[stripped]) === 0) {
        rest = rest.slice(nums[stripped].length);
        stripped++;
        if (rest.charAt(0) === '、' || rest.charAt(0) === '，') {
            rest = rest.slice(1);
        }
    }
    if (stripped === 0) {
        // 对不上就整句原样拿去查：宁可查不到回落朗读，也别把口诀剪坏
        rest = text || '';
    }
    if (rest) {
        // 「七，数数吧」这一档（两把合计 4~8）没有整句录音：口诀表只从 9 起，
        // 整句丢进去只会从尾巴上查到「数数吧」，合计那个数当场被吞掉，
        // 听着就是「二六……数数吧」，念的不对。拆成两句：合计单念一个数，
        // 再接「数数吧」——数字那批录音（nNN.ogg）里都有
        var cut = rest.indexOf('，数数吧');
        if (cut > 0) {
            parts.push(rest.slice(0, cut));
            parts.push('数数吧');
        } else {
            parts.push(rest);
        }
    }
    return parts;
}

/** 数字牌的点数念法：日志写「2万」，嘴里说「二万」 */
var SAY_NUM = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];

/** 字牌说全名：单念一个「东」容易听成「冬」 */
var SAY_HONOR = {
    '东': '东风', '南': '南风', '西': '西风', '北': '北风',
    '中': '红中', '发': '发财', '白': '白板'
};

/**
 * 照牌面念：日志写「2万」念「二万」，写「东」念「东风」。
 *
 * <p>外号那一套见 {@link spokenTile}；这里是保底的说法。两个用处：
 * 一张牌本来就没有外号（三条、西风），或者这张牌的外号**还没录进语音包**
 * （新加的叫法要先跑一遍 TTS），都得退回到牌名，否则这句就哑了。
 *
 * @param raw 日志里的牌名
 * @returns {string} 牌名的念法，认不出就原样返回
 */
function plainTileName(raw) {
    if (!raw) {
        return '';
    }
    if (SAY_HONOR[raw]) {
        return SAY_HONOR[raw];
    }
    var matched = /^([1-9])([万条筒])$/.exec(raw);
    return matched ? SAY_NUM[Number(matched[1])] + matched[2] : raw;
}

/**
 * 把日志里的牌名改成能念的说法。
 *
 * <p>牌桌上有外号的先说外号（语料在 banter.js 的 {@code TILE_SAY}）：「幺鸡」
 * 「大饼」「万无一失」「不会打的打八万」，这比「一条」「一筒」「五万」更像
 * 牌桌上说的话。红中、红锥两种叫法在桌上都听得见，随机来。
 *
 * <p>没有外号的牌照常规念，见 {@link plainTileName}。
 *
 * @param raw 日志里的牌名
 * @returns {string} 要说出口的叫法，认不出就原样返回
 */
function spokenTile(raw) {
    if (!raw) {
        return '';
    }
    // 有行话先说行话：报牌要的是「牌桌上怎么叫」，不是「牌面上怎么写」
    var slang = tileSayFor(raw);
    return slang || plainTileName(raw);
}

/**
 * 念出刚打出的那张牌。
 *
 * <p>出牌是每个回合都有的动作，光敲一下桌子听不出打的是哪一张，所以把牌叫出来：
 * 有行话就说行话（「幺鸡」「大饼」「万无一失」），没有就念牌名（「二万」「东风」），
 * 说法见 {@link spokenTile}。
 *
 * <p>敲桌声**无条件先响**，牌名念得出来就叠上去：朗读这条链路靠不住（见
 * {@link playSfx} 的说明），出牌这种每回合都有的动作不能指望它，否则一旦
 * 语音哑了，整局打下来就再没有出牌的声音。
 *
 * @param raw     日志里的牌名，例如「2万」
 * @param speaker 说话人昵称，电脑牌搭子用自己的嗓子念
 */
function sayDiscard(raw, speaker) {
    if (!soundOn('sfx')) {
        return;
    }
    var now = Date.now();
    // 只去重「同一个人同一张牌」：点牌和日志两条路都会报一次，那种才是重复。
    // 不能按「180 毫秒内的出牌全部跳过」——网络抖一下、手机卡一下，一次轮询会
    // 同时带回好几家的出牌，那样只有第一张念得出来，后面的全哑了，
    // 听感就是「念牌一会有一会没有」
    var key = (speaker || '') + '|' + raw;
    if (SoundBox.lastSfx.discardKey === key && now - SoundBox.lastSfx.discard < 250) {
        return;
    }
    SoundBox.lastSfx.discard = now;
    SoundBox.lastSfx.discardKey = key;
    var ctx = audioCtx();
    if (ctx) {
        SFX.discard(ctx.currentTime + 0.01);
    }
    if (SoundBox.reportMode === 'off') {
        // 只留敲桌声：嫌念牌啰嗦的，一个都不念
        return;
    }
    // 报牌只说这一张牌：有外号说外号，没有就念牌名（见 spokenTile）。
    // 以前这里让俏皮话先插一嘴，结果「北风那个吹啊」念完，没人知道打的是哪张
    if (SoundBox.reportMode !== 'all' && !keyTile(raw)) {
        // 「关键牌」档位：不是这几张就不开口，只留敲桌声
        return;
    }
    var text = spokenTile(raw);
    if (!text) {
        return;
    }
    // 报牌优先级最低：碰杠胡插到它前面先喊，但这一句不会被丢掉，排着队也会说完。
    // 真人自己没有录音，借第四副嗓子（妞妞）念，别让这一声掉回合成腔
    var who = speaker || playerClipSpeaker();
    // 这句叫法还没录进语音包（新加的外号要先跑一遍 TTS）：退回牌名再说一遍。
    // 「每张牌都得念出来」不能靠录音齐不齐——有牌名录音垫底，至少张张有声；
    // 系统里再没有中文音色，也不会整句丢掉（见 speak）
    if (who && !voiceClipUrl(who, text)) {
        var plain = plainTileName(raw);
        if (plain && plain !== text) {
            text = plain;
        }
    }
    var opts = {rate: 1.0, pitch: 0.94, speaker: who};
    var spec = voiceSpec(who);
    if (spec) {
        opts.tone = spec.tone;
        opts.voice = spec.voice;
    }
    speak(text, 1, opts, trackLevel('sfx'));
}

/**
 * 这张牌算不算「值得开口」的关键牌。
 *
 * <p>只有选了「关键牌」档位才只看这些：八万和幺鸡是牌桌上的梗，字牌报出来能听清
 * 是谁打了什么；一二三四五筒条这种一张接一张的，每张都念就成了念经。
 * 默认档位是「每张都念」。
 *
 * @param raw 日志里的牌名
 * @returns {boolean}
 */
function keyTile(raw) {
    return !!raw && (raw === '8万' || raw === '1条' || !!SAY_HONOR[raw]);
}

/**
 * 从日志里认出这一句是谁说的。
 *
 * <p>服务端每条动作日志都以玩家昵称开头（「低音炮 打出「2万」」），取第一个
 * 空格前那个词跟 {@link AI_PERSONAS} 对一对；对不上（自己、其他真人、结算
 * 文案）就当没有说话人，照旧用面板里挑的默认音色。
 *
 * <p>还要回头看一眼座位表：真人可以自己起名叫「低音炮」，那也得用自己的嗓子，
 * 不能一听名字就给人换腔调。
 *
 * @param line 一条对局日志
 * @returns {string} 电脑牌搭子的昵称；认不出给空串
 */
function speakerOfLine(line) {
    var matched = /^([^\s：:]{1,12})\s/.exec(String(line || ''));
    if (!matched || !aiPersona(matched[1])) {
        return '';
    }
    var list = (window.S && window.S.view && window.S.view.players) || [];
    for (var index = 0; index < list.length; index++) {
        if (list[index] && list[index].name === matched[1]) {
            // 座位表说得清：不是电脑就是真人借了这名字
            return list[index].ai ? matched[1] : '';
        }
    }
    // 座位表里查不到（刚坐下、日志还没跟上）：名字对得上就当牌搭子
    return matched[1];
}

/**
 * 按日志新行配音效：碰、吃、杠、扭、胡、报牌、荒庄都在这一处判断。
 *
 * <p>放在日志上而不是放在按钮上，是因为对手和电脑的动作没有按钮可点；
 * 本人的动作两边都会调，靠 playSfx 的去重兜住。
 *
 * <p>电脑牌搭子各有一副嗓子：日志开头认得出是谁，这句就用谁的嗓门喊，
 * 一桌听得出三家是三个人。
 *
 * @param line 一条对局日志
 */
function sfxForLog(line) {
    if (!line) {
        return;
    }
    var who = speakerOfLine(line);
    // 只认「胡牌」这个说法：局末那句「这一手已经成胡，点「胡」结算」是提示，
    // 牌还没胡，别抢着喊
    if (/胡牌/.test(line)) {
        var hu = playSfx('hu', 500, who);
        // 紧跟着补一声这把是怎么胡的：摸来的、别人打的、还是抢的杠
        sayHuWay(line, who);
        return hu;
    }
    if (/抢杠|杠/.test(line)) {
        return playSfx('gang', 300, who);
    }
    if (/碰/.test(line)) {
        return playSfx('peng', 300, who);
    }
    if (/吃/.test(line)) {
        return playSfx('chi', 300, who);
    }
    // 「起手拿到 N 张花牌，可以扭花」只是告知能扭，真扭了才喊
    if (/扭/.test(line) && !/可以扭/.test(line)) {
        return playSfx('niu', 300, who);
    }
    if (/荒庄|流局/.test(line)) {
        return playSfx('huang', 800, who);
    }
    if (/扣听|听/.test(line)) {
        return playSfx('ting', 500, who);
    }
    if (/摸/.test(line)) {
        return playSfx('draw', 180, who);
    }
    // 出牌日志固定写成「低音炮 打出「2万」」，把引号里的牌名念出来
    var played = /打出「([^」]{1,4})」/.exec(line);
    if (played) {
        return sayDiscard(played[1], who);
    }
}

/**
 * 胡牌那一声是哪种胡法：自摸、吃胡、还是碰胡。
 *
 * <p>结算日志里已经写明来路：摸来的写「自摸，各家付…」，别人打出来的写
 * 「张三 点炮，付…」，抢别人补杠的牌则牌型里带「抢杠胡」。光喊一句「胡了」，
 * 听不出是摸的还是别人喂的——桌上最关心的恰恰是这个。
 *
 * <p>牌桌上的说法：别人打出来的叫「吃胡」，抢杠那张是别人碰、杠出来的，叫「碰胡」。
 *
 * @param line 结算日志那一行
 * @returns {string} 「自摸」「吃胡」或「碰胡」
 */
function huWayOf(line) {
    if (/自摸/.test(line)) {
        return '自摸';
    }
    if (/抢杠/.test(line)) {
        return '碰胡';
    }
    return '吃胡';
}

/**
 * 补一句这把是怎么胡的，排在「胡了」后面说。
 *
 * <p>走队列而不是直接开口：喊完「胡了」（或那句俏皮话）再接这三个字，
 * 才像一个人连着说的话；直接 playVoiceClip 会把刚喊到一半的「胡了」掐掉。
 *
 * @param line    结算日志那一行
 * @param speaker 谁胡的（电脑牌搭子用自己的嗓子）
 */
function sayHuWay(line, speaker) {
    if (!soundOn('sfx')) {
        return;
    }
    // 自己胡的时候没有昵称可传，也借第四副嗓子，别让「自摸」两个字掉回合成腔
    var who = speaker || playerClipSpeaker();
    var opts = {rate: 1.04, pitch: 0.96, speaker: who};
    var spec = voiceSpec(who);
    if (spec) {
        opts.tone = spec.tone;
        opts.voice = spec.voice;
    }
    speak(huWayOf(line), 4, opts, trackLevel('sfx'));
}

/**
 * 倒计时音：最后 6 秒滴答、3 秒转急；轮到自己还没出牌就催一句。
 *
 * <p>只在秒数变化时响（轮询一秒好几次，不去重会变成机关枪）。
 * 秒数变大说明新回合，把「这回合催过了」的标志清掉。
 *
 * @param view   牌桌状态
 * @param active 计时是否在走
 * @param sec    剩余秒数
 */
function soundOnTimer(view, active, sec) {
    if (!active) {
        SoundBox.timerSec = -1;
        SoundBox.timerUrged = false;
        return;
    }
    if (sec > SoundBox.timerSec) {
        SoundBox.timerUrged = false;
    }
    if (sec === SoundBox.timerSec) {
        return;
    }
    SoundBox.timerSec = sec;
    if (sec > 0 && sec <= 3) {
        playSfx('warn', 200);
    } else if (sec > 0 && sec <= 6) {
        playSfx('tick', 200);
    }
    var mine = view && view.mySeat === view.currentSeat && view.phase === 'TURN';
    if (mine && sec > 0 && sec <= 6 && !SoundBox.timerUrged) {
        SoundBox.timerUrged = true;
        urge();
    }
}

/** 三路滑杆：控件 id → 存档键 */
var SOUND_SLIDERS = {setMusic: 'music', setSfx: 'sfx', setVoice: 'voice'};

/** 存档键 → 控件 id（上面那张表反过来） */
var SLIDER_OF_KIND = {music: 'setMusic', sfx: 'setSfx', voice: 'setVoice'};

/** 报牌档位的中文名，给面板上那个小标签用 */
var REPORT_LABELS = {key: '关键牌', all: '每张都念', off: '不念'};

/** 把三路滑杆、音色、报牌档位刷成存档里的值 */
function syncSoundControls() {
    var value = soundSettings();
    for (var id in SOUND_SLIDERS) {
        if (!Object.prototype.hasOwnProperty.call(SOUND_SLIDERS, id)) {
            continue;
        }
        var kind = SOUND_SLIDERS[id];
        var el = $(id);
        if (el) {
            el.value = value[kind];
        }
        showVolumePercent(kind, value[kind]);
    }
    syncVoiceControls();
}

/**
 * 语种的中文名，给音色下拉做后缀。
 *
 * @param lang 例如 zh-CN / en-US
 * @returns {string} 中文 / 英文 / 原样
 */
function langLabel(lang) {
    if (/^zh/i.test(lang || '')) {
        return '中文';
    }
    if (/^en/i.test(lang || '')) {
        return '英文';
    }
    return String(lang || '');
}

/**
 * 把「音色角色」「朗读音色」「出牌报牌」三个下拉刷成存档里的值。
 *
 * <p>音色列表是系统给的，随环境变（换了台机器、装没装语音包都不一样），
 * 所以每次打开面板都照着当前列表重建一遍，选过的那个再按名字回填。
 *
 * <p>一条音色都没有时下拉里也要有句说明，别让人对着空白框猜是不是坏了。
 */
function syncVoiceControls() {
    var toneSel = $('setVoiceTone');
    if (toneSel) {
        var toneHtml = '';
        for (var index = 0; index < VOICE_TONES.length; index++) {
            toneHtml += '<option value="' + escapeHtml(VOICE_TONES[index].key) + '">'
                + escapeHtml(VOICE_TONES[index].label) + '</option>';
        }
        toneSel.innerHTML = toneHtml;
        toneSel.value = toneOf().key;
        var toneLabel = $('toneNow');
        if (toneLabel) {
            toneLabel.textContent = toneOf().label;
        }
    }

    var sel = $('setVoiceName');
    if (sel) {
        var list = listVoicesForPicker();
        var html = list.length
            ? '<option value="">跟随系统</option>'
            : '<option value="">没找到语音包</option>';
        for (var voiceIndex = 0; voiceIndex < list.length; voiceIndex++) {
            var tag = list[voiceIndex].sex ? langLabel(list[voiceIndex].lang) + '·' + list[voiceIndex].sex : langLabel(list[voiceIndex].lang);
            html += '<option value="' + escapeHtml(list[voiceIndex].name) + '">'
                + escapeHtml(list[voiceIndex].name) + '（' + escapeHtml(tag) + '）</option>';
        }
        sel.innerHTML = html;
        sel.value = SoundBox.voiceName || '';
        var label = $('voiceNameNow');
        if (label) {
            label.textContent = SoundBox.voiceName || '跟随系统';
        }
        var count = $('voiceCount');
        if (count) {
            var zh = listZhVoices().length;
            if (!list.length) {
                count.textContent = '系统里一个语音包都没有';
            } else if (zh) {
                count.textContent = '本机可用 ' + zh + ' 个中文音色';
            } else {
                count.textContent = '本机没装中文音色，下面列的是全部 ' + list.length + ' 个';
            }
        }
    }

    var mode = $('setReportMode');
    if (mode) {
        mode.value = SoundBox.reportMode;
    }
    var modeLabel = $('reportNow');
    if (modeLabel) {
        modeLabel.textContent = REPORT_LABELS[SoundBox.reportMode] || REPORT_LABELS.key;
    }
    renderAiVoices();
}

/**
 * 把三个牌搭子的试听按钮刷出来。
 *
 * <p>名字和嗓子只有 {@link AI_PERSONAS} 这张表说得准，按钮也从表里生成，
 * 改人设不用再动一遍 HTML——两处对不上就会出现「按钮写着低音炮、
 * 念出来却是亮嗓姐」。
 */
function renderAiVoices() {
    var box = $('aiVoiceList');
    if (!box) {
        return;
    }
    var html = '';
    for (var index = 0; index < AI_PERSONAS.length; index++) {
        var value = AI_PERSONAS[index];
        html += '<button type="button" class="ai-voice" data-ai="' + escapeHtml(value.name) + '">'
            + '<b>' + escapeHtml(value.name) + '</b>'
            + '<span>' + escapeHtml(toneOf(value.tone).label) + '</span>'
            + '</button>';
    }
    box.innerHTML = html;
}

/**
 * 用某个牌搭子的嗓子念一句，让人当场听出这个人是什么动静。
 *
 * <p>念的是和音色试听同一句，方便跟自己的音色比。
 *
 * @param name 牌搭子昵称
 */
function previewAiVoice(name) {
    var spec = voiceSpec(name);
    if (!spec) {
        return;
    }
    var level = trackLevel('sfx');
    // 有录音就先放录音：这才是它平时喊牌的那副嗓子，跟系统合成腔比才知道好在哪。
    // 走 speak 的 urgent 通道，别跟牌桌上排着的话抢队，也别被它们挡在后面
    if (voiceClipUrl(name, '我是' + name)) {
        speak('我是' + name, 4,
            {rate: 1.0, pitch: 0.94, tone: spec.tone, voice: spec.voice, speaker: name}, level, true);
        return;
    }
    // 没有录音（旧版本没带语音包）才让系统念长一点的那句
    speak('我是' + name + '，' + TONE_SAMPLE, 4,
        {rate: 1.0, pitch: 0.94, tone: spec.tone, voice: spec.voice}, level, true);
}

/**
 * 把某一路的音量数字写到滑杆旁边（0~100）。
 *
 * @param kind    music / sfx / voice
 * @param percent 百分比，传非数字就当这一路的默认值
 */
function showVolumePercent(kind, percent) {
    var label = $(kind + 'Now');
    var numberValue = Number(percent);
    if (isNaN(numberValue)) {
        numberValue = SOUND_DEFAULTS[kind];
    }
    var clamped = Math.round(Math.max(0, Math.min(100, numberValue)));
    // 滑杆轨道按「已选 / 未选」两段画：原生 range 只有一条轨道，
    // 以前整条都是金色渐变，60% 和 100% 看着一模一样，玩家以为拉满了
    var slider = $(SLIDER_OF_KIND[kind] || '');
    if (slider) {
        slider.style.setProperty('--vol', clamped + '%');
    }
    if (!label) {
        return;
    }
    label.textContent = clamped + '%';
}

/**
 * 拖动滑杆时的即时预览：改总线、刷数字，都不写存档。
 *
 * <p>拖一次会冒出几十个 input 事件，每个都落盘既没必要，手感也发涩；
 * 真正的存档等松手（change）再写，那时候 {@link saveSoundSettings} 会按存档值再推一遍。
 *
 * @param kind    music / sfx / voice
 * @param percent 0~100
 */
function previewVolume(kind, percent) {
    var numberValue = Number(percent);
    if (isNaN(numberValue)) {
        numberValue = SOUND_DEFAULTS[kind];
    }
    numberValue = Math.max(0, Math.min(100, numberValue));
    showVolumePercent(kind, numberValue);
    var ctx = SoundBox.ctx;
    if (!ctx) {
        return;
    }
    var currentTime = ctx.currentTime;
    if (kind === 'music' && SoundBox.musicBus && SoundBox.bgmOn) {
        SoundBox.musicBus.gain.setValueAtTime(MUSIC_TRIM * numberValue / 100, currentTime);
    } else if (kind === 'sfx' && SoundBox.sfxBus) {
        SoundBox.sfxBus.gain.setValueAtTime(numberValue / 100, currentTime);
        // 播报没有持续的声源，不滴一声就不知道调到多大了
        previewTick(numberValue);
    }
    // 人声走系统朗读，下一句才会用上新音量，这里没什么可预览的
}

/**
 * 拖「动作播报」滑杆时滴一声试听。
 *
 * @param percent 0~100，拉到 0 就不响了
 */
function previewTick(percent) {
    if (percent <= 0 || !SoundBox.ctx) {
        return;
    }
    var now = Date.now();
    if (SoundBox.lastSfx.tick && now - SoundBox.lastSfx.tick < PREVIEW_GAP) {
        return;
    }
    SoundBox.lastSfx.tick = now;
    SFX.tick(SoundBox.ctx.currentTime + 0.01);
}

/** 给设置面板里的三路滑杆挂事件（只挂一次） */
function bindSoundControls() {
    syncSoundControls();
    for (var id in SOUND_SLIDERS) {
        if (!Object.prototype.hasOwnProperty.call(SOUND_SLIDERS, id)) {
            continue;
        }
        var el = $(id);
        if (!el) {
            continue;
        }
        el.addEventListener('input', function () {
            previewVolume(SOUND_SLIDERS[this.id], this.value);
        });
        el.addEventListener('change', function () {
            var patch = {};
            patch[SOUND_SLIDERS[this.id]] = Number(this.value);
            saveSoundSettings(patch);
        });
    }
    bindVoiceControls();
}

/** 试听用的固定一句：换音色、换角色都念它，才好比出差别 */
var TONE_SAMPLE = '八万出手，心里踏实，不会打了就打八万';

/**
 * 给「音色角色」「朗读音色」「出牌报牌」三个下拉挂事件。
 *
 * <p>选完立刻念同一句：音色和角色光看名字挑不出来，得听见才知道对不对味；
 * 两处念同一句还有个好处——换角色时能听出是调子变了，还是嗓子变了。
 *
 * <p>报牌档位同理，选「不念」就什么都不响，当场就能确认。
 */
function bindVoiceControls() {
    var toneSel = $('setVoiceTone');
    if (toneSel) {
        toneSel.addEventListener('change', function () {
            saveVoiceSettings({tone: this.value});
            syncVoiceControls();
            // urgent：试听要立刻听见，不用等牌桌上排着的那几句
            speak(TONE_SAMPLE, 4, {rate: 1.0, pitch: 0.94}, trackLevel('sfx'), true);
        });
    }
    var voiceSel = $('setVoiceName');
    if (voiceSel) {
        voiceSel.addEventListener('change', function () {
            saveVoiceSettings({name: this.value});
            syncVoiceControls();
            speak(TONE_SAMPLE, 4, {rate: 1.0, pitch: 0.94}, trackLevel('sfx'), true);
        });
    }
    var modeSel = $('setReportMode');
    if (modeSel) {
        modeSel.addEventListener('change', function () {
            saveVoiceSettings({mode: this.value});
            syncVoiceControls();
            if (this.value === 'off') {
                return;
            }
            speak(spokenTile('8万'), 4, {rate: 1.0, pitch: 0.94}, trackLevel('sfx'), true);
        });
    }
    // 牌搭子试听：按钮是 renderAiVoices 现生成的，所以事件挂在容器上，
    // 点哪个用哪个名字找人设（不用 closest，老 WebView 上也稳）
    var aiBox = $('aiVoiceList');
    if (aiBox) {
        aiBox.addEventListener('click', function (ev) {
            var el = ev && ev.target;
            while (el && el !== aiBox && !(el.getAttribute && el.getAttribute('data-ai'))) {
                el = el.parentNode;
            }
            if (!el || el === aiBox) {
                return;
            }
            previewAiVoice(el.getAttribute('data-ai'));
        });
    }
}

/** 恢复默认声音设置，并把面板上的控件拨回去（不重复挂事件） */
function resetSound() {
    saveSoundSettings(SOUND_DEFAULTS);
    saveVoiceSettings({name: '', mode: 'key', tone: 'plain'});
    syncSoundControls();
}

/**
 * 启动声音：等第一次触摸解锁、切到后台暂停、把面板同步成存档值。
 *
 * <p>在启动流程里调一次就够，之后各处只用 startBgm / playSfx / urge。
 */
function initAudio() {
    if (SoundBox.bound) {
        return;
    }
    SoundBox.bound = true;
    document.addEventListener('pointerdown', unlockAudio, {passive: true});
    document.addEventListener('keydown', unlockAudio);
    // 选过的音色和报牌档位先读出来，后面念牌都按这个走
    applyVoiceSettings();
    // 音色列表是异步来的：先探一次，等 voiceschanged 再探，探明了才敢判断能不能喊
    detectZhVoice();
    if (window.speechSynthesis && window.speechSynthesis.addEventListener) {
        window.speechSynthesis.addEventListener('voiceschanged', function () {
            detectZhVoice();
            // 列表晚到时设置面板已经铺好了，下拉得再填一次，不然里面只有「跟随系统」
            syncVoiceControls();
        });
    }
    document.addEventListener('visibilitychange', function () {
        if (document.hidden) {
            // 切到后台只是先停下来：浏览器本来就会把后台的声卡收走，
            // 这里主动停掉排程，回来才不会一口气补出一串过期音符
            stopBgm(true);
            stopSpeech();
        } else if (SoundBox.wantBgm) {
            startBgm();
        }
    });
    bindSoundControls();
    // 首页一进来就开始放：先记下「要放」，玩家第一次点下去（解锁音频）就响
    startBgm();
}
