package com.majiang.majiang.domain;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 *
 * @author Administrator
 * 骰子的bean
 */
@Setter
@Getter
@ToString
public class Dice {
    /**
     * 骰子的点数，1~6的整数
     */
    private int num;

}
