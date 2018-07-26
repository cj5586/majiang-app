package com.majiang.majiang.domain;

import lombok.Getter;
import lombok.Setter;

/**
 *
 * @author Administrator
 * 风牌的bean：包含  东、南、西、北、中、发、白
 *              1、 2、  3、 4、  5、 6、 7
 */
@Getter
@Setter
public class MaJiangWind extends MaJiang{
    @Override
    public String toString() {
        StringBuilder maJiangWindStr = new StringBuilder();
        maJiangWindStr.append("[");
        switch (this.getType()) {
            case 4:
                maJiangWindStr.append("东");
                break;
            case 5:
                maJiangWindStr.append("南");
                break;
            case 6:
                maJiangWindStr.append("西");
                break;
            case 7:
                maJiangWindStr.append("北");
                break;
            case 8:
                maJiangWindStr.append("中");
                break;
            case 9:
                maJiangWindStr.append("发");
                break;
            case 10:
                maJiangWindStr.append("白");
                break;
        }
        maJiangWindStr.append("]");
        return maJiangWindStr.toString();
    }

    @Override
    public boolean equals(Object obj) {
        return super.getType() == ((MaJiang)obj).getType();
    }
}
