package com.majiang.app.server.api;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图片套系目录：把 {@code assets/images/skins} 里的图按「套系名-部位」分组，并出缩略图。
 *
 * <p>规矩是「放文件就生效」：{@code 套系名-bg/desk/face/back.扩展名}，扫出几套就出几套，
 * 前端拿到清单自己拼样式、自己画卡片，以后加皮肤不用改代码。
 *
 * <p>同一部位放了好几种格式时按 {@code png > webp > jpg} 取一个；
 * 只放了一部分也算一套，缺的部位前端会保留玩家自己选的那层。
 *
 * @author PC
 */
public final class SkinCatalog {

    private static final String TAG = "SkinCatalog";

    /** 图片套系目录（assets 内） */
    private static final String SKIN_DIR = "images/skins";

    /**
     * 文件名的意思：套系名-部位.扩展名。
     *
     * <p>套系名允许带连字符和中文，所以前半段是贪婪匹配；
     * 部位只认 bg（首页背景）、desk（台面）、face（牌面）、back（牌背）四个。
     */
    private static final Pattern SKIN_FILE = Pattern.compile(
            "(.+?)-(bg|desk|face|back)\\.(png|jpg|jpeg|webp)$", Pattern.CASE_INSENSITIVE);

    /** 部位清单，顺序就是返回时的顺序 */
    private static final List<String> SKIN_ROLES = Arrays.asList("bg", "desk", "face", "back");

    /** 缩略图最长边：卡片在横屏只有 38~58px 高，按 3 倍屏给到 320 已经够用 */
    private static final int SKIN_THUMB_MAX = 320;

    private static final Gson GSON = new GsonBuilder().serializeNulls().create();

    private final Context context;

    public SkinCatalog(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * 列出能凑成套的图片。
     *
     * @return 每套一条 {@code {id, name, bg, desk, face, back, layers}}；
     *         某部位没图就没有那个键，{@code layers} 是这套实际有几个部位
     */
    public List<Map<String, Object>> list() {
        Map<String, Map<String, String>> groups = new TreeMap<>();
        String[] files;
        try {
            files = context.getAssets().list(SKIN_DIR);
        } catch (IOException iOException) {
            Log.w(TAG, "读取图片套系目录失败，按空处理", iOException);
            return new ArrayList<>();
        }
        if (files == null) {
            return new ArrayList<>();
        }

        for (String file : files) {
            if (file == null) {
                continue;
            }
            Matcher matcher = SKIN_FILE.matcher(file);
            if (!matcher.matches()) {
                continue;
            }
            String id = matcher.group(1);
            String role = matcher.group(2).toLowerCase(Locale.ROOT);
            String ext = matcher.group(3).toLowerCase(Locale.ROOT);
            Map<String, String> group = groups.get(id);
            if (group == null) {
                group = new LinkedHashMap<>();
                groups.put(id, group);
            }
            String old = group.get(role);
            if (old == null || rank(ext) < rank(extensionOf(old))) {
                group.put(role, file);
            }
        }

        Map<String, String> names = displayNames();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> entry : groups.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            String name = names.get(id);
            item.put("name", name == null || name.trim().isEmpty() ? id : name.trim());
            int layers = 0;
            for (String role : SKIN_ROLES) {
                String file = entry.getValue().get(role);
                if (file != null) {
                    // 路径照原样带中文，前端拿去做 CSS 之前会自己 encodeURI
                    item.put(role, "/" + SKIN_DIR + "/" + file);
                    // 缩略图走本机缩图接口：几百 KB 的原图缩到 320px 再给卡片用，
                    // 设置一打开不用解码十几张原图，也不会把内存顶爆
                    item.put(role + "Thumb", "/thumbs/" + file);
                    layers++;
                }
            }
            item.put("layers", layers);
            out.add(item);
        }
        return out;
    }

    /**
     * 皮肤缩略图：把 assets 里的原图缩到 320px，缓存在 cacheDir，给设置面板的小卡片用。
     *
     * <p>原图动辄几百 KB 到 1MB，十几套拆进三组后一屏要几十张，直接拿原图解码会把
     * 低端机的内存顶爆。缩略图第一次请求时生成，之后读缓存。
     *
     * <p>缓存文件名带上原图字节数：换了图自然生成新文件，不会一直吃旧缓存；
     * 旧文件留在缓存目录里由系统按空间回收，不值得为它加清理逻辑。
     *
     * @param name assets/images/skins 下的纯文件名，不含路径
     * @return 生成好的 JPEG；文件名不合法、图读不出来时返回 null
     */
    public File thumbFile(String name) {
        if (name == null || name.isEmpty()
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || !SKIN_FILE.matcher(name).matches()) {
            return null;
        }
        File dir = new File(context.getCacheDir(), "skin-thumbs");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }

        byte[] raw;
        try (InputStream in = context.getAssets().open(SKIN_DIR + "/" + name)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int readBytes;
            while ((readBytes = in.read(chunk)) > 0) {
                buffer.write(chunk, 0, readBytes);
            }
            raw = buffer.toByteArray();
        } catch (IOException iOException) {
            Log.w(TAG, "缩略图读原图失败：" + name, iOException);
            return null;
        }

        File out = new File(dir, name + "-" + raw.length + ".jpg");
        if (out.isFile() && out.length() > 0) {
            return out;
        }

        Bitmap source = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            int sample = 1;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            while (longest / (sample * 2) >= SKIN_THUMB_MAX) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            source = BitmapFactory.decodeByteArray(raw, 0, raw.length, options);
            if (source == null) {
                return null;
            }
            int sourceWidth = source.getWidth();
            int sourceHeight = source.getHeight();
            float scale = Math.min(1f, SKIN_THUMB_MAX / (float) Math.max(sourceWidth, sourceHeight));
            scaled = scale < 1f
                    ? Bitmap.createScaledBitmap(source, Math.max(1, Math.round(sourceWidth * scale)),
                    Math.max(1, Math.round(sourceHeight * scale)), true)
                    : source;
            File tmp = new File(dir, out.getName() + ".tmp");
            try (FileOutputStream output = new FileOutputStream(tmp)) {
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, output)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return null;
                }
            }
            if (!tmp.renameTo(out)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return null;
            }
            return out;
        } catch (Exception exception) {
            Log.w(TAG, "生成皮肤缩略图失败：" + name, exception);
            return null;
        } finally {
            if (scaled != null && scaled != source) {
                scaled.recycle();
            }
            if (source != null) {
                source.recycle();
            }
        }
    }

    /**
     * 读图片套系的中文名对照表。
     *
     * <p>同目录放一个 {@code skins.json}，写成 {@code {"stack": "栈桥实拍"}}；
     * 没写或写坏了都不影响出卡片，只是卡片上显示套系名本身。
     *
     * @return 套系名到显示名的映射，读不到就给空表
     */
    private Map<String, String> displayNames() {
        Map<String, String> out = new LinkedHashMap<>();
        String text = AssetReader.read(context, SKIN_DIR + "/skins.json", null);
        if (text == null) {
            return out;
        }
        try {
            Map<?, ?> raw = GSON.fromJson(text, Map.class);
            if (raw == null) {
                return out;
            }
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (entry.getKey() != null && entry.getValue() instanceof String) {
                    out.put(String.valueOf(entry.getKey()), (String) entry.getValue());
                }
            }
        } catch (Exception exception) {
            Log.w(TAG, "图片套系名称表格式不对，改用套系名显示", exception);
        }
        return out;
    }

    /**
     * 扩展名优先级：数字小的先选中。
     *
     * @param extension 小写扩展名
     * @return png 0、webp 1、jpg 2、其余 3
     */
    private static int rank(String extension) {
        if ("png".equals(extension)) {
            return 0;
        }
        if ("webp".equals(extension)) {
            return 1;
        }
        if ("jpg".equals(extension) || "jpeg".equals(extension)) {
            return 2;
        }
        return 3;
    }

    /**
     * 取文件名的扩展名。
     *
     * @param file 文件名
     * @return 小写扩展名，没有点号时给空串
     */
    private static String extensionOf(String file) {
        int dot = file.lastIndexOf('.');
        return dot < 0 ? "" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
