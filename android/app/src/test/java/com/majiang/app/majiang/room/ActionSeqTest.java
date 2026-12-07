package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * O-07：动作幂等。
 *
 * <p>弱网里最气人的一幕：牌打出去了，回包在路上丢了，玩家以为没打成功又点一次，
 * 服务端照着又执行一遍——牌又弹回来、或者「碰」了两次。前端现在每一手带 seq，
 * 服务端见过更大的号就记下，来的是旧号/同号直接当重复请求，只回快照不执行。
 */
public class ActionSeqTest {

    private static Room newRoom() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        return new Room("r-seq", "测试房", new GameSettings(), false, scheduler, 0);
    }

    @Test
    public void 同一个序号第二次来算重复() {
        Room room = newRoom();
        assertFalse("第一次肯定要执行", room.isReplayAction("t1", 1));
        room.markActionSeq("t1", 1);
        assertTrue("回包丢了重发同一个号，不能再执行一遍", room.isReplayAction("t1", 1));
        assertFalse("下一手是新号", room.isReplayAction("t1", 2));
        room.markActionSeq("t1", 2);
        assertTrue("比记下的还旧，也当重复", room.isReplayAction("t1", 1));
    }

    @Test
    public void 不带序号的老客户端照旧执行() {
        Room room = newRoom();
        room.markActionSeq("t1", 5);
        assertFalse("seq=0 表示老客户端，不参与幂等判断", room.isReplayAction("t1", 0));
        assertFalse("负数同理", room.isReplayAction("t1", -1));
        assertFalse("没 token 也不拦", room.isReplayAction(null, 3));
    }

    @Test
    public void 重进房间拿起点接着数就不再被当成重复() {
        Room room = newRoom();
        room.markActionSeq("t1", 12);
        // 刷新 / 重进房间后前端本地归零，第一手又发 1 —— 服务端当重复丢掉，玩家点了没反应
        assertTrue("本地从 1 重数会被吞掉（这是要修的现象）", room.isReplayAction("t1", 1));
        // 现在 state 把起点带下去，前端拿它初始化自己的计数
        assertEquals("state 下发的起点必须是这一座最后处理过的号", 12, room.lastActionSeqOf("t1"));
        assertFalse("起点 +1 发出去要能真的执行", room.isReplayAction("t1", room.lastActionSeqOf("t1") + 1));
        assertEquals("没打过动作的座位起点是 0", 0, room.lastActionSeqOf("t9"));
    }

    @Test
    public void 不同座位各记各的号() {
        Room room = newRoom();
        room.markActionSeq("t1", 7);
        assertFalse("别人的号跟我无关", room.isReplayAction("t2", 1));
        assertTrue("自己还是重复", room.isReplayAction("t1", 7));
    }
}
