package com.majiang.majiang;

import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * 临时工具：把 images/image.png（9 列 x 4 行的整版牌面）切成单张透明 PNG。
 * 版面顺序：第 1 行 筒 1-9，第 2 行 条 1-9，第 3 行 万 1-9，第 4 行 东南西北中发白。
 * 输出：static/images/tiles/{code}.png（code 0-8 万，9-17 条，18-26 筒，27-33 字牌）。
 */
public class TileSheetCutter {

    private static final String SRC = "src/main/resources/static/images/image.png";
    private static final String OUT = "src/main/resources/static/images/tiles";
    private static final int W = 144;
    private static final int H = 182;
    /** 版面每行的上下边界（实测墨迹范围） */
    private static final int[][] ROW_BAND = {{0, 310}, {319, 628}, {634, 939}, {967, 1275}};

    @Test
    public void cut() throws Exception {
        // 只有显式指定 -Dtilecut=true 时才重新切图，避免每次跑测试都覆盖资源
        org.junit.Assume.assumeTrue(Boolean.getBoolean("tilecut"));
        BufferedImage src = ImageIO.read(new File(SRC));
        int sw = src.getWidth();
        int bg = src.getRGB(0, 0);
        int br = (bg >> 16) & 255;
        int bgg = (bg >> 8) & 255;
        int bb = bg & 255;
        File dir = new File(OUT);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("无法创建目录 " + OUT);
        }
        int[] rowStartCode = {18, 9, 0, 27};
        for (int r = 0; r < 4; r++) {
            int y0 = ROW_BAND[r][0] + 3;
            int y1 = ROW_BAND[r][1] - 3;
            int cols = r == 3 ? 7 : 9;
            for (int c = 0; c < cols; c++) {
                int x0 = (int) Math.round((double) c * sw / 9) + 3;
                int x1 = (int) Math.round((double) (c + 1) * sw / 9) - 3;
                BufferedImage cell = src.getSubimage(x0, y0, x1 - x0, y1 - y0);
                BufferedImage scaled = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = scaled.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                g.drawImage(cell, 0, 0, W, H, null);
                g.dispose();
                for (int y = 0; y < H; y++) {
                    for (int x = 0; x < W; x++) {
                        int p = scaled.getRGB(x, y);
                        int pr = (p >> 16) & 255;
                        int pg = (p >> 8) & 255;
                        int pb = p & 255;
                        int sat = Math.max(pr, Math.max(pg, pb)) - Math.min(pr, Math.min(pg, pb));
                        int lum = (pr * 30 + pg * 59 + pb * 11) / 100;
                        // 只保留有彩色或深色的笔画：底色、灰色分隔线、投影全部透明
                        boolean keep = sat > 30 || lum < 118;
                        scaled.setRGB(x, y, keep ? (0xFF000000 | (p & 0xFFFFFF)) : 0x00FAF6EA);
                    }
                }
                int code = rowStartCode[r] + c;
                File out = new File(dir, code + ".png");
                ImageIO.write(scaled, "png", out);
                // 统计外圈是否还有残留
                int ring = 0;
                for (int y = 0; y < H; y++) {
                    for (int x = 0; x < W; x++) {
                        if (x > 1 && x < W - 2 && y > 1 && y < H - 2) {
                            continue;
                        }
                        if (((scaled.getRGB(x, y) >>> 24) & 255) > 40) {
                            ring++;
                        }
                    }
                }
                System.out.println("write " + out.getName() + " " + out.length() / 1024 + "KB ring=" + ring);
            }
        }
    }
}
