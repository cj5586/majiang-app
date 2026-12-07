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

/**
 * 带签名的本地 JSON 存档。
 *
 * <p>原来的存档就是一份明文 JSON：把手机连上电脑，改 wallet.json 里的分数、
 * 或者改 scores.json、link-game.json 再传回去，App 下次启动照单全收。
 * 这里在明文外面套一层信封：
 *
 * <pre>{"v":2,"sig":"&lt;HMAC-SHA256&gt;","data":"&lt;原来的 JSON 文本&gt;"}</pre>
 *
 * <p>签名由 {@link ArchiveSigner} 完成：Android 上是 {@link KeystoreSigner}（密钥不可导出，
 * BUG-057），JVM 单测/兜底是 {@link HmacSigner}。只改 data 不改 sig 是过不了校验的。
 * 校验不过时按约定回滚到 {@code .bak} 里上一次合法内容，同时往 {@link TamperLog} 记一笔。
 *
 * <p>升级兼容：老存档是旧推导密钥签的，读取时先试当前密钥、再试 {@code legacy}；
 * 旧密钥验过就立刻用新密钥重签，之后不再依赖旧密钥。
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
    /**
     * 当前签名器
     */
    private final ArchiveSigner signer;
    /**
     * 上一代签名器（旧推导密钥）：升级上来的存档靠它认一次
     */
    private final ArchiveSigner legacy;
    /**
     * 信封读写的 JSON 序列化
     */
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
     * 纯密钥用法：JVM 单测、脚本工具。
     *
     * @param file 存档文件，可以还不存在
     * @param key  签名密钥；空串也能跑，只是没防护意义
     * @deprecated BUG-059：这条构造只会产出 HMAC 签名，线上根本不用它。
     *     生产代码应该显式传 {@link ArchiveSigner}（Android 上是 Keystore 私钥），
     *     否则「单测全绿」和「线上真能验」是两件事。新代码不要再用，JVM 夹具除外。
     */
    @Deprecated
    public SecureJsonFile(File file, String key) {
        this(file, new HmacSigner(key), null);
    }

    /**
     * @param file   存档文件
     * @param signer 当前签名器
     */
    public SecureJsonFile(File file, ArchiveSigner signer) {
        this(file, signer, null);
    }

    /**
     * @param file   存档文件
     * @param signer 当前签名器
     * @param legacy 上一代签名器，可为 null
     */
    public SecureJsonFile(File file, ArchiveSigner signer, ArchiveSigner legacy) {
        this.file = file;
        this.bak = new File(file.getParentFile(), file.getName() + ".bak");
        this.signer = signer == null ? new HmacSigner("") : signer;
        this.legacy = legacy;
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
            Verified v = readVerifiedEx(file);
            if (v != null) {
                if (v.legacy || !markerExists()) {
                    // 旧密钥签的（从旧版本升上来）或老版本明文：认下内容，立刻用当前密钥重签
                    write(file, v.data);
                    write(bak, v.data);
                }
                lastSaved = v.data;
                return v.data;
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
            boolean kept = file.exists() || write(file, text);
            if (kept) {
                // BUG-060：写成功就把「这份存档没存进去」的标记消掉，别让提示只亮不灭
                ArchiveHealth.markHealthy(file.getParentFile(), file.getName());
            }
            return kept;
        }
        if (file.exists() && readVerified(file) != null) {
            copy(file, bak);
        }
        // BUG-058：写失败必须留痕。签名不可用 / rename 被占用 / 磁盘满都走这条；
        // 先原样重试一次（这类失败大多是瞬时的），仍然不行就把 false 交回去，由调用点记一笔
        boolean ok = write(file, text);
        if (!ok) {
            ok = write(file, text);
        }
        if (!ok) {
            return false;
        }
        // 头一次写存档时没有「上一版」可备份：直接把这一版复制一份，
        // 免得主文件刚写出来就被改，回滚时连个落点都没有
        if (!bak.exists()) {
            copy(file, bak);
        }
        lastSaved = text;
        // BUG-060：重试成功（瞬时故障已过去）也要把未恢复的失败标记清掉
        ArchiveHealth.markHealthy(file.getParentFile(), file.getName());
        return true;
    }

    /**
     * save 返回 false 时调一次，把「这份存档没写进去」记到独立错误通道（BUG-058）。
     *
     * <p>为什么让调用点显式调，而不是 save 内部自己记：调用点知道业务后果
     * （是分数丢了、订单丢了还是次数丢了），写进记录里的原因才有人看得懂。
     *
     * @param reason 业务原因，例如「分数账本写入失败，本局分数可能丢失」
     */
    public void noteSaveFailure(String reason) {
        ArchiveHealth.noteFailure(file.getParentFile(), file.getName(), reason);
        // O-29：这条要能跟着日志一起导出，光记在 ArchiveHealth 里玩家带不出来
        RunLog.e("archive", file.getName() + " 写入失败：" + reason, null);
    }

    /**
     * 读一份文件并校验，返回里面的 payload。
     *
     * @param src 存档文件
     * @return 校验通过的 payload；不存在 / 格式不对 / 签名不对返回 null
     */
    private String readVerified(File src) {
        Verified v = readVerifiedEx(src);
        return v == null ? null : v.data;
    }

    /**
     * 读一份文件并校验，附带「是不是旧密钥签的」
     *
     * @param src 存档文件
     * @return 校验结果；不通过返回 null
     */
    private Verified readVerifiedEx(File src) {
        String text = readText(src);
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        // 结构性判断：是信封就只认签名，签不对直接判篡改——绝不能因为它「解析失败」就退回明文重签
        if (looksLikeEnvelope(text)) {
            return verify(text);
        }
        // BUG-053：明文只放行一次。以前只看迁移锁那一个文件，删掉锁就能让明文重新过校验；
        // 现在「锁 / 升级标记 / 上一版备份」任意一处证明这份存档写过信封，明文一律当改分。
        if (migrationLocked()) {
            return null;
        }
        if (write(file, text)) {
            lockMigration();
            return new Verified(text, false);
        }
        // 老明文存档升级时写不进去：调用方会按「没有存档」处理，等于整份数据丢失，
        // 必须留下痕迹（BUG-058）
        noteSaveFailure("老存档升级写盘失败，本次启动按无存档处理");
        return null;
    }

    /**
     * 校验结果：payload + 是否用了旧密钥（需要重签）
     */
    private static final class Verified {
        final String data;
        final boolean legacy;

        Verified(String data, boolean legacy) {
            this.data = data;
            this.legacy = legacy;
        }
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
     * 只认信封：先按当前密钥验，再按旧密钥验（升级兼容），都不对返回 null
     */
    private Verified verify(String text) {
        try {
            JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
            if (!obj.has("sig") || !obj.has("data")) {
                return null;
            }
            String data = obj.get("data").getAsString();
            String sig = obj.get("sig").getAsString();
            // BUG-057：签不出来时是 null/空串，绝不能让它混过校验；
            // HMAC 定长 64，ECDSA 是变长 DER，这里只挡掉明显不合法的长度
            if (sig == null || sig.length() < 32 || sig.length() > 2048 || (sig.length() & 1) != 0) {
                return null;
            }
            if (signer.verify(data, sig)) {
                return new Verified(data, false);
            }
            if (legacy != null && legacy.verify(data, sig)) {
                return new Verified(data, true);
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 只认信封的字符串版本
     */
    private String readEnvelope(String text) {
        Verified v = verify(text);
        return v == null ? null : v.data;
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
        String sig = sign(payload);
        if (sig == null) {
            // 签不出来就不写：宁可不保存，也不能写出一个下次必然判篡改的坏信封
            return false;
        }
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            JsonObject obj = new JsonObject();
            obj.addProperty("v", VERSION);
            obj.addProperty("sig", sig);
            obj.addProperty("data", payload);
            gson.toJson(obj, writer);
            writer.flush();
            IoUtil.closeQuietly(out);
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
            IoUtil.closeQuietly(out);
            tmp.delete();
        }
    }

    /**
     * 签名：交给当前签名器，失败返回 null
     */
    private String sign(String payload) {
        try {
            return signer.sign(payload);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 判断加密文件旁边有没有「已迁移」标记，防止重复迁移。
     *
     * @return 有标记返回 true
     */
    /**
     * 判断加密文件旁边有没有「已迁移」标记，防止重复迁移。
     *
     * @return 有标记返回 true
     */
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

    /**
     * 判断当前是不是已经有人拿到了迁移锁（避免两个进程同时迁移同一个文件）。
     *
     * @return 已被锁返回 true
     */
    /**
     * 判断当前是不是已经有人拿到了迁移锁（避免两个进程同时迁移同一个文件）。
     *
     * @return 已被锁返回 true
     */
    private boolean migrationLocked() {
        File lock = migrationLock();
        // 锁本身按信封校验（直接读，不再 new SecureJsonFile，免得锁被改成明文时递归）
        if (lock.exists() && readEnvelope(lock) != null) {
            return true;
        }
        // 备份是合法信封、或升级标记在，都说明这份存档早就写过信封格式
        return markerExists() || readEnvelope(bak) != null;
    }

    /**
     * 抢迁移锁，抢到之后才能改文件，改完在 finally 里放锁。
     */
    /**
     * 抢迁移锁，抢到之后才能改文件，改完在 finally 里放锁。
     */
    private void lockMigration() {
        new SecureJsonFile(migrationLock(), signer, legacy).save("migrated");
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

    /**
     * 复制文件（迁移旧明文存档时用）。
     *
     * @param from 源文件
     * @param to   目标文件
     */
    /**
     * 复制文件（迁移旧明文存档时用）。
     *
     * @param from 源文件
     * @param to   目标文件
     */
    private void copy(File from, File to) {
        FileInputStream in = null;
        FileOutputStream out = null;
        try {
            in = new FileInputStream(from);
            out = new FileOutputStream(to);
            byte[] buf = new byte[4096];
            int readBytes;
            while ((readBytes = in.read(buf)) > 0) {
                out.write(buf, 0, readBytes);
            }
            out.flush();
        } catch (Exception e) {
            // 备份失败不影响本次写入，只是少了一层保险
        } finally {
            IoUtil.closeQuietly(in);
            IoUtil.closeQuietly(out);
        }
    }

    /**
     * 把文件整份读成文本。
     *
     * @param src 源文件
     * @return 文件内容，读不到时返回 null
     */
    /**
     * 把文件整份读成文本。
     *
     * @param src 源文件
     * @return 文件内容，读不到时返回 null
     */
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
            int readBytes;
            while ((readBytes = reader.read(buf)) > 0) {
                sb.append(buf, 0, readBytes);
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            IoUtil.closeQuietly(in);
        }
    }

}
