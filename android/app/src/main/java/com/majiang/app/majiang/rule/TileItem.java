package com.majiang.app.majiang.rule;

import lombok.Getter;
import lombok.Setter;

/**
 * 一张具体的牌（带唯一 id，便于前端渲染与去重）。
 * @author PC
 */
@Getter
@Setter
public class TileItem {

    /** 唯一 id：0 ~ 137 */
    private int id;

    /** 牌编码 0 ~ 35，见 {@link Tile} */
    private int code;

    public TileItem() {
    }

    public TileItem(int id, int code) {
        this.id = id;
        this.code = code;
    }

    public String name() {
        return Tile.name(code);
    }

    @Override
    public String toString() {
        return name() + "#" + id;
    }
}
