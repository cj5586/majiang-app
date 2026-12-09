package com.majiang.app.majiang.room;

import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 仅为编译 rule 包准备的占位类。
 *
 * <p>安卓的 Wall.restoreFrom 要求传入 RoomSnapshot.WallSnap，而 RoomSnapshot 在 room 包里、
 * 依赖一大堆房间状态。这里只把 Wall 真正读到的字段摆出来，让 rule 包能单独编译、
 * 单独生成 fixtures；真正的 RoomSnapshot 不会用这个文件。
 */
public class RoomSnapshot {

    public static class WallSnap {
        public List<TileItem> tiles = new ArrayList<>();
        public int index;
        public int frontTaken;
        public int tailTaken;
        public Set<Integer> takenPos = new HashSet<>();
        public List<Integer> holeStacks = new ArrayList<>();
        public int flippedPos;
        public int flippedSlot;
        public int diceA;
        public int diceB;
    }
}
