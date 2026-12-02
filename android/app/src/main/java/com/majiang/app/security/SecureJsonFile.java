package com.majiang.app.security;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 带签名的本地 JSON 存档。
 *
 * <p>原来的存档就是一份明文 JSON：把手机连上电脑，改 wallet.json 里的分数、
 * 或者改 scores.json、link-game.json 再传回去，App 下次启动照单全收。
 * 这里在明文外面套一层信封：
 *
 * <pre>{"v":2,"sig":"&lt;HMAC-SHA256&gt;","data":"&lt;原来的 JSON 文本&gt;"}</pre>
 *
 * <p>签名密钥由「内置盐 + 应用签名证书 + 设备号」现算（见 {@link Integrity}），
 * 只改 data 不改 sig 是过不了校验的。校验不过时按约定回滚到 {@code .bak}
 * 里上一次合法内容，同时往 {@link TamperLog} 记一笔给设置页展示。
 *
 * <p>老版本留下的明文存档第一次读到时自动升级成签名格式；一旦写过签名存档，
 * 再出现明文一律按篡改处理——否则把文件改回明文就能绕过校验。
 *
 * <p>这个类不依赖 Android，单测直接在 JVM 上跑。
 *
 * @author PC
 */
public class SecureJsonFile {

    /**
     * 信封格式版本
     */
    private static final int VERSION = 2;

    private final File file;
    /**
     * 上一次合法内容的快照：主文件校验不过时退到这儿
     */
    private final File bak;
    private final String key;
    private final Gson gson = new Gson();

    /**
     * 本次进程里有没有查出来存档被改过
     */
    private boolean tampered;
    /**
     * 上次交给调用方 / 刚写下去的 payload，内容没变就不重复落盘
     */
    private String lastSaved = "";

    /**
     * @param file 存档文件，可以还不存在
     * @param key  签名密钥（{@link Integrity#key}），空串也能跑，只是没防护意义
     */
    public SecureJsonFile(File file, String key) {
        this.file = file;
        this.bak = new File(file.getParentFile(), file.getName() + ".bak");
        this.key = key == null ? "" : key;
    }

    /**
     * 本次进程里是否查出过篡改。设置页据此提示「数据异常」。
     *
     * @return 查出过就是 true
     */
    public boolean isTampered() {
        return tampered;
    }

    /**
     * 读存档并校验签名，读出来的就是原来那份 JSON 文本。
     *
     * <p>每次改动之前都要调一次：金手指改的是内存里的对象，
     * 这里以磁盘（且签名正确）的内容为准，内存里被改过的值会被这份盖掉。
     *
     * @return payload（JSON 文本）；文件不存在或实在恢复不了返回 null
     */
    public synchronized String load() {
        File dir = file.getParentFile();
        if (file.exists()) {
            String payload = readVerified(file);
            if (payload != null) {
                if (!markerExists()) {
                    // 老版本的明文存档：认下内容，立刻签名，之后再改文件就认得出来
                    write(file, payload);
                    write(bak, payload);
                }
                lastSaved = payload;
                return payload;
            }
            // 主存档校验不过：先记一笔，再用备份回滚到上一次合法值
            tampered = true;
            TamperLog.record(dir, file.getName() + " 内容校验失败");
            String restored = readVerified(bak);
            if (restored != null) {
                moveToCorrupt(file);
                write(file, restored);
                lastSaved = restored;
                return restored;
            }
            // 备份也没了：坏文件留证据，交给调用方按「没有存档」处理
            moveToCorrupt(file);
            return null;
        }
        // 主存档不见了：备份还在就说明不是正常首次启动，恢复回去并记一笔
        if (bak.exists()) {
            String restored = readVerified(bak);
            if (restored != null) {
                tampered = true;
                TamperLog.record(dir, file.getName() + " 存档缺失，已从备份恢复");
                write(file, restored);
                lastSaved = restored;
                return restored;
            }
        }
        return null;
    }

    /**
     * 写存档：主文件换成签名后的新内容，旧内容先挪进 {@code .bak}。
     *
     * <p>只备份「能通过校验」的旧内容：要是主文件已经被改过，
     * 那份坏内容不能顶掉备份里真正合法的上一版。
     *
     * @param payload 原来的 JSON 文本
     * @return 写成功返回 true
     */
    public synchronized boolean save(String payload) {
        String text = payload == null ? "{}" : payload;
        if (text.equals(lastSaved)) {
            // 内容没变：主文件还在就不用重写，被删了才补一份回去
            return file.exists() || write(file, text);
        }
        if (file.exists() && readVerified(file) != null) {
            copy(file, bak);
        }
        if (!write(file, text)) {
            return false;
        }
        // 头一次写存档时没有「上一版」可备份：直接把这一版复制一份，
        // 免得主文件刚写出来就被改，回滚时连个落点都没有
        if (!bak.exists()) {
            copy(file, bak);
        }
        lastSaved = text;
        return true;
    }

    /**
     * 读一份文件并校验，返回里面的 payload。
     *
     * @param src 存档文件
     * @return 校验通过的 payload；不存在 / 格式不对 / 签名不对返回 null
     */
    private String readVerified(File src) {
        String text = readText(src);
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        // 结构性判断：是信封就只认签名，签不对直接判篡改——绝不能因为它「解析失败」就退回明文重签
        if (looksLikeEnvelope(text)) {
            return readEnvelope(text);
        }
        // BUG-053：明文只放行一次。以前只看迁移锁那一个文件，删掉锁就能让明文重新过校验；
        // 现在「锁 / 升级标记 / 上一版备份」任意一处证明这份存档写过信封，明文一律当改分。
        if (migrationLocked()) {
            return null;
        }
        if (write(file, text)) {
            lockMigration();
            return text;
        }
        return null;
    }

    /**
     * 这段文本是不是信封结构（有 sig + data 两个字段，不看签名对不对）
     */
    private boolean looksLikeEnvelope(String text) {
        try {
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            return obj.has("sig") && obj.has("data");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 只认信封：签名对得上返回里面的 payload，否则 null
     */
    private String readEnvelope(String text) {
        try {
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            if (obj.has("sig") && obj.has("data")) {
                String data = obj.get("data").getAsString();
                String sig = obj.get("sig").getAsString();
                return sig.equalsIgnoreCase(sign(data)) ? data : null;
            }
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    /**
     * 读文件并只按信封校验（不碰明文分支，避免递归）
     */
    private String readEnvelope(File src) {
        String text = readText(src);
        return text == null ? null : readEnvelope(text);
    }

    /**
     * 把 payload 包成信封写进指定文件。
     *
     * @return 写成功返回 true
     */
    private boolean write(File target, String payload) {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            JsonObject obj = new JsonObject();
            obj.addProperty("v", VERSION);
            obj.addProperty("sig", sign(payload));
            obj.addProperty("data", payload);
            gson.toJson(obj, writer);
            writer.flush();
            close(out);
            out = null;
            if (!tmp.renameTo(target)) {
                // 有的机型上 rename 会因为文件被占用失败，退化成直接覆盖
                copy(tmp, target);
            }
            ensureMarker();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            close(out);
            tmp.delete();
        }
    }

    /**
     * 签名：HMAC-SHA256，输出小写十六进制
     */
    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            // 算不出签名就写个空串：这份存档下次读会校验不过，但总比崩了强
            return "";
        }
    }

    private boolean markerExists() {
        return marker().exists();
    }

    /**
     * 明文迁移锁：写一份签名文件当凭证（BUG-047）。
     *
     * <p>跟 .v2 标记的区别是它也带签名：删掉锁会让下一份明文重新被认下来，
     * 但锁里记着这份存档已经迁移过，正常路径不会再产生明文。
     *
     * @return 锁文件
     */
    private File migrationLock() {
        return new File(file.getParentFile(), "." + file.getName() + ".migrated");
    }

    private boolean migrationLocked() {
        File lock = migrationLock();
        // 锁本身按信封校验（直接读，不再 new SecureJsonFile，免得锁被改成明文时递归）
        if (lock.exists() && readEnvelope(lock) != null) {
            return true;
        }
        // 备份是合法信封、或升级标记在，都说明这份存档早就写过信封格式
        return markerExists() || readEnvelope(bak) != null;
    }

    private void lockMigration() {
        new SecureJsonFile(migrationLock(), key).save("migrated");
    }

    /**
     * 升级标记按「每个存档一个」：wallet.json 对应 .wallet.json.v2。
     *
     * <p>不能全目录共用一个标记：老版本升级上来时几份存档都是明文，
     * 谁先被读到谁建标记，后面那几份就会被当成篡改，白白丢一次数据。
     *
     * @return 这个存档自己的标记文件
     */
    private File marker() {
        return new File(file.getParentFile(), "." + file.getName() + ".v2");
    }

    /**
     * 升级标记：这个存档写过一次签名格式之后，明文就不再算「老格式」
     */
    private void ensureMarker() {
        File marker = marker();
        if (marker.exists()) {
            return;
        }
        try {
            if (!marker.createNewFile()) {
                return;
            }
        } catch (Exception e) {
            return;
        }
        try {
            Writer writer = new OutputStreamWriter(new FileOutputStream(marker), StandardCharsets.UTF_8);
            writer.write(String.valueOf(VERSION));
            writer.flush();
            writer.close();
        } catch (Exception e) {
            // 标记里写什么不重要，文件存在就行
        }
    }

    /**
     * 坏存档留证据：排查「分没了」全靠它
     */
    private void moveToCorrupt(File src) {
        File bad = new File(src.getParentFile(), src.getName() + ".corrupt");
        if (bad.exists() && !bad.delete()) {
            return;
        }
        if (!src.renameTo(bad)) {
            // 改不了名就算了，后面会用备份覆盖它
        }
    }

    private void copy(File from, File to) {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } catch (Exception e) {
            // 备份失败不影响本次写入，只是少了一层保险
        } finally {
            close(in);
            close(out);
        }
    }

    private String readText(File src) {
        if (!src.exists()) {
            return null;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(src);
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[1024];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            close(in);
        }
    }

    private void close(java.io.Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Exception ignored) {
            // 关闭失败没有补救手段，忽略
        }
    }
}
