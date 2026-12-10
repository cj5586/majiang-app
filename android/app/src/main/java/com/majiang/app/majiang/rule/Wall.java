package com.majiang.app.majiang.rule;

import com.majiang.app.majiang.room.RoomSnapshot;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 牌墙：138 张（万条筒各 36 + 风牌 16 + 箭牌 12 + 花牌 2）。
 * 洗牌、掷骰子定起手位置、摸牌、翻混牌。
 * @author PC
 */
public class Wall {

    /** 136 张普通牌 + 春夏两张花牌 */
    private final List<TileItem> tiles = new ArrayList<>(138);
    private final Random random;
    private int index;
    private int diceA;
    private int diceB;
    /** 从牌墙正面摸走的张数（普通摸牌、补花补张） */
    private int frontTaken;
    /**
     * 已经从正面取走、但不在牌头连续前缀里的位置（庄家跳牌留下的洞）。
     * 摸牌走到这些位置直接跳过，牌墙剩余张数才不会被多算。
     */
    private final Set<Integer> takenPos = new HashSet<>();
    /** 跳牌让哪几叠少了一张（0 基叠序号）：前端据此把这一叠画成半叠 */
    private final List<Integer> holeStacks = new ArrayList<>();

    /** 从牌墙尾部取走的张数（杠补牌、四风扭补牌） */
    private int tailTaken;
    /**
     * 摇骰翻开的查混牌在牌墙里的位置（-1 表示还没翻）。
     * <p>
     * 这张牌<b>不从牌墙里抽走</b>：它就是牌墙上翻开亮着的那一张（相当于牌墙的「杠尾」标记），
     * 只是不参与摸牌。这样牌墙的张数、墩位和「从牌尾往回数第 N 叠」始终对得上，
     * 不会因为翻走一张牌把后面每一叠都挪半格。
     */
    private int flippedPos = -1;
    /** 翻开的查混牌所在墩位（0 = 摇骰开门那一叠，按摸牌顺序数），-1 表示没有 */
    private int flippedSlot = -1;

    public Wall(Random random) {
        this.random = random;
        build();
        shuffle();
    }

    /**
     * 码牌墙：按规则把整副牌洗好、切好，各花色的位置也一并算出来。
     */
    private void build() {
        tiles.clear();
        int id = 0;
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                tiles.add(new TileItem(id++, code));
            }
        }
        tiles.add(new TileItem(id++, Tile.FLOWER_SPRING));
        tiles.add(new TileItem(id, Tile.FLOWER_SUMMER));
    }

    public void shuffle() {
        Collections.shuffle(tiles, random);
        diceA = random.nextInt(6) + 1;
        diceB = random.nextInt(6) + 1;
        int offset = (diceA + diceB) % 4;
        // 按骰子点数错开起手位置
        Collections.rotate(tiles, -offset * 4);
        index = 0;
        flippedPos = -1;
        flippedSlot = -1;
        takenPos.clear();
        holeStacks.clear();
    }

    /**
     * 摇骰开门：从牌头数过去 {@code stacks} 叠当留墩（牌尾），牌头从第 stacks+1 叠开始抓。
     * <p>
     * 做法是把整副牌往左转 2*stacks 张，让真正的牌头落在列表第 0 张：之后正面摸牌照旧从第 0 张走，
     * 数过去的那几叠自然堆到列表末尾——也就是牌尾，杠补牌正好从这几叠往回取。
     *
     * @param stacks 从开门家门前数过去的叠数（两把骰子的点数合计）
     */
    public void skipFrontStacks(int stacks) {
        if (stacks <= 0) {
            return;
        }
        // 至少给后面留两张，别把整副牌都转成留墩
        int skip = Math.min(stacks * 2, Math.max(0, tiles.size() - 2));
        if (skip <= 0) {
            return;
        }
        Collections.rotate(tiles, -skip);
        index = 0;
        frontTaken = 0;
        tailTaken = 0;
        flippedPos = -1;
        flippedSlot = -1;
        takenPos.clear();
        holeStacks.clear();
    }

    public void sortHands() {
        // 无实际作用，保留语义清晰
    }

    public TileItem draw() {
        // 翻开的查混牌留在牌墙上亮着，摸牌时跳过去（它已经被翻开放到桌面中间了）
        while (index < tiles.size() && (index == flippedPos || takenPos.contains(index))) {
            index++;
        }
        if (index >= tiles.size()) {
            frontTaken = index;
            return null;
        }
        TileItem tileitem = tiles.get(index++);
        takenPos.add(index - 1);
        // 按「牌墙正面占掉几张」计，翻过去的那张也算一格，前端一墩一墩才对得上
        frontTaken = index;
        return tileitem;
    }

    /**
     * 庄家跳牌的第二张：隔开一整叠，取再下一叠上面那张。
     * <p>
     * 牌墙是 1、2、3 叠这么排的：第一张走牌头那一叠的上面，这张取第 3 叠的上面，
     * 中间第 2 叠一张不动——所以牌头不往前推，牌墙上留下一个洞（第 3 叠少上面那张）。
     * 之后的摸牌照旧从牌头一张一张来，走到洞里那张就跳过去。
     */
    public TileItem drawJump() {
        // 本叠剩的一张、被隔开那一整叠的两张都留着，目标在第 3 叠的上面
        int target = index + 3;
        while (target < tiles.size() && (target == flippedPos || takenPos.contains(target))) {
            target++;
        }
        if (target >= tiles.size()) {
            return draw();
        }
        TileItem tileitem = tiles.get(target);
        takenPos.add(target);
        holeStacks.add(target / 2);
        return tileitem;
    }

    /** 剩余可摸张数（不含翻开的查混牌） */
    public int remaining() {
        int left = tiles.size() - index;
        for (int index2 = index; index2 < tiles.size(); index2++) {
            if (takenPos.contains(index2)) {
                left--;
            }
        }
        if (flippedPos >= index && flippedPos < tiles.size()) {
            left--;
        }
        return Math.max(0, left);
    }

    /** 从牌尾取一张（用于杠补牌 / 四风扭补牌） */
    public TileItem drawFromTail() {
        if (remaining() <= 0) {
            return null;
        }
        int pos = tiles.size() - 1;
        // 牌尾可能压着翻开的查混牌，或者已经被牌头摸走的牌：都跳过去，继续往牌头方向取。
        // 查混牌只亮着、不参与摸牌，不能把它当成牌墙的尽头（否则杠/扭花会提前判荒庄）。
        while (pos >= index && (pos == flippedPos || takenPos.contains(pos))) {
            pos--;
        }
        if (pos < index) {
            return null;
        }
        TileItem tileitem = tiles.remove(pos);
        tailTaken++;
        // 删的是中间一张：它上面那些位置（查混牌、已摸走的位置）整体前移一格
        if (flippedPos > pos) {
            flippedPos--;
        }
        if (!takenPos.isEmpty()) {
            Set<Integer> shifted = new HashSet<>();
            for (int takenIndex : takenPos) {
                shifted.add(takenIndex > pos ? takenIndex - 1 : takenIndex);
            }
            takenPos.clear();
            takenPos.addAll(shifted);
        }
        return tileitem;
    }

    /** 跳牌留下的半叠（0 基叠序号）：前端把这些叠画成只剩一张 */
    public List<Integer> getHoleStacks() {
        return holeStacks;
    }

    /** 牌墙正面已被摸走的张数 */
    public int getFrontTaken() {
        return frontTaken;
    }

    /** 牌墙尾部已被取走的张数 */
    public int getTailTaken() {
        return tailTaken;
    }

    /**
     * 摇骰翻混牌：从牌尾往回数第 {@code stacks} 叠，翻开那一叠上面的一张牌。
     * <p>
     * 一叠按两张牌计，最后一叠就是牌墙末尾的两张。翻开的牌<b>留在牌墙上</b>（亮着，不参与摸牌），
     * 由 {@link #hunOf(int)} 推算出真正的混牌。
     *
     * @param stacks 骰子点数（2~12），表示从牌尾倒数第几叠
     */
    public TileItem flipFromTail(int stacks) {
        int remain = tiles.size() - index;
        if (remain <= 0 || flippedPos >= 0) {
            return null;
        }
        int stack = Math.max(1, Math.min(stacks, Math.max(1, remain / 2)));
        int pos = tiles.size() - 1 - (stack - 1) * 2;
        if (pos < index) {
            pos = tiles.size() - 1;
        }
        flippedPos = pos;
        // 翻的是这一叠上面那张（奇数位），所在墩位 = pos / 2
        flippedSlot = pos / 2;
        return tiles.get(pos);
    }

    /** 翻开的查混牌所在墩位（0 = 牌墙第一叠），-1 表示没有 */
    public int getFlippedSlot() {
        return flippedSlot;
    }

    /**
     * 翻开的这张牌能不能用来定混：花牌（春夏）不算——花牌本来就不进普通牌序，
     * 拿它推「下一张是混」毫无意义，只能重摇。
     */
    public static boolean canBeHunIndicator(int code) {
        return code >= 0 && code < Tile.KIND_COUNT && !Tile.isFlower(code);
    }

    /**
     * 把翻开的牌放回牌墙（撤销一次翻混）：翻到花牌时用。
     * <p>
     * 这张牌从来没被抽走，只是打了个「翻开亮着」的标记，撤销就是把这个标记清掉，
     * 之后 {@link #flipFromTail(int)} 可以重新翻。
     */
    public void undoFlip() {
        flippedPos = -1;
        flippedSlot = -1;
    }

    public List<TileItem> remainingTiles() {
        List<TileItem> list = new ArrayList<>(tiles.size());
        for (int index3 = index; index3 < tiles.size(); index3++) {
            if (index3 != flippedPos && !takenPos.contains(index3)) {
                list.add(tiles.get(index3));
            }
        }
        return list;
    }

    public int getDiceA() {
        return diceA;
    }

    public int getDiceB() {
        return diceB;
    }

    /**
     * 完整牌墙（138 张原始列表）— 供 RoomSnapshot 用
     */
    public List<TileItem> getTiles() {
        return tiles;
    }

    /**
     * 当前摸牌头指针 — 供 RoomSnapshot 用
     */
    public int getIndex() {
        return index;
    }

    /**
     * 已占用位置集合 — 供 RoomSnapshot 用
     */
    public Set<Integer> getTakenPos() {
        return takenPos;
    }

    /**
     * 翻开的查混牌位置 — 供 RoomSnapshot 用
     */
    public int getFlippedPos() {
        return flippedPos;
    }

    /**
     * 从快照恢复完整牌墙状态 — 供房主被杀后新房主接盘用。
     * <p>直接把传入的快照字段逐格塞进来，构造函数/洗牌/开门的逻辑全部跳过，
     * 因为快照里这些早就做完了。
     */
    public void restoreFrom(RoomSnapshot.WallSnap snap) {
        tiles.clear();
        tiles.addAll(snap.tiles);
        index = snap.index;
        frontTaken = snap.frontTaken;
        tailTaken = snap.tailTaken;
        takenPos.clear();
        takenPos.addAll(snap.takenPos);
        holeStacks.clear();
        holeStacks.addAll(snap.holeStacks);
        flippedPos = snap.flippedPos;
        flippedSlot = snap.flippedSlot;
        diceA = snap.diceA;
        diceB = snap.diceB;
    }

    /** 由翻开的牌决定混牌：「下一张」为混 */
    public static int hunOf(int indicatorCode) {
        if (indicatorCode < 0 || indicatorCode >= Tile.KIND_COUNT) {
            return -1;
        }
        if (Tile.isNumber(indicatorCode)) {
            int base = indicatorCode - (Tile.rank(indicatorCode) - 1);
            int rank = Tile.rank(indicatorCode);
            int nextRank = rank == 9 ? 1 : rank + 1;
            return base + nextRank - 1;
        }
        if (indicatorCode >= 27 && indicatorCode <= 30) {
            return indicatorCode == 30 ? 27 : indicatorCode + 1;
        }
        return indicatorCode == 33 ? 31 : indicatorCode + 1;
    }
}
