package com.majiang.app.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

/**
 * 非对称（ECDSA）签名路径的回归用例（BUG-059）。
 *
 * <p>补这条的原因：原来 {@link SecureJsonFileTest} 全走 {@code SecureJsonFile(File, String)}
 * 那条 HMAC 构造，而线上跑的是 Keystore 的 EC 私钥。两套签名语义并存时，
 * 「单测全绿」证明不了线上那条路能用——057 的 legacy 漏洞就是这么漏过去的。
 *
 * <p>这里用一个纯 JVM 的 EC 签名器（{@link EcSigner}）模拟线上语义，
 * 锁住四件事：EC 往返、改 data 必须判篡改、旧密钥签的存档会被迁移成 EC 签、
 * 迁移之后旧密钥就验不过了。
 */
public class SecureJsonFileEcdsaTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File file() {
        return new File(folder.getRoot(), "scores.json");
    }

    /**
     * EC 这条件：存了能读回来，且不再算篡改
     */
    @Test
    public void ecdsaRoundTrip() throws Exception {
        EcSigner ec = new EcSigner();
        SecureJsonFile store = new SecureJsonFile(file(), ec, null);
        assertTrue(store.save("{\"老王\":20}"));

        SecureJsonFile again = new SecureJsonFile(file(), ec, null);
        assertEquals("{\"老王\":20}", again.load());
        assertFalse(again.isTampered());
        // 文件里是 ECDSA 的变长 DER，HMAC 那套「定长 64」语义认不出来——
        // 这正是两套语义不能共存的证据
        JsonObject env = envelope(read(file()));
        assertFalse(new HmacSigner("old-key").verify(
                env.get("data").getAsString(), env.get("sig").getAsString()));
    }

    /**
     * 只改 data、保留原 sig：EC 验不过 → 判篡改 + 回滚到上一版
     */
    @Test
    public void ecdsaTamperRejected() throws Exception {
        EcSigner ec = new EcSigner();
        SecureJsonFile store = new SecureJsonFile(file(), ec, null);
        store.save("{\"老王\":10}");
        store.save("{\"老王\":20}");

        // 手工把分数改成 999，签名不动
        JsonObject env = envelope(read(file()));
        env.addProperty("data", "{\"老王\":999}");
        write(file(), env.toString());

        SecureJsonFile again = new SecureJsonFile(file(), ec, null);
        assertEquals("{\"老王\":10}", again.load());
        assertTrue(again.isTampered());
        assertTrue(TamperLog.read(folder.getRoot()).size() > 0);
    }

    /**
     * 旧密钥签的存档：认一次、立刻用 EC 重签；之后旧密钥就再也验不过了
     * （也就是「legacy 只生效一次」的存档侧表现）
     */
    @Test
    public void legacySignatureMigratedToEcdsa() throws Exception {
        HmacSigner legacy = new HmacSigner("old-key");
        // 2.0.106 之前写出来的存档：只有旧 HMAC 签名
        new SecureJsonFile(file(), legacy, null).save("{\"老王\":20}");

        EcSigner ec = new EcSigner();
        SecureJsonFile upgraded = new SecureJsonFile(file(), ec, legacy);
        assertEquals("{\"老王\":20}", upgraded.load());
        assertFalse(upgraded.isTampered());

        // 迁移后落盘的是 EC 签的信封：EC 能验，旧 HMAC 验不过
        JsonObject env = envelope(read(file()));
        String data = env.get("data").getAsString();
        String sig = env.get("sig").getAsString();
        assertTrue(ec.verify(data, sig));
        assertFalse(legacy.verify(data, sig));
    }

    private JsonObject envelope(String text) {
        JsonObject obj = JsonParser.parseString(text).getAsJsonObject();
        assertNotNull(obj.get("sig"));
        assertNotNull(obj.get("data"));
        return obj;
    }

    private String read(File src) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8);
    }

    private void write(File target, String text) throws Exception {
        Writer writer = new OutputStreamWriter(new FileOutputStream(target),
                StandardCharsets.UTF_8);
        writer.write(text);
        writer.flush();
        writer.close();
    }

    /**
     * 纯 JVM 的 EC 签名器：语义与 {@link KeystoreSigner} 一致（secp256r1 + SHA256withECDSA），
     * 只是密钥在内存里——单测模拟线上那套路径用，不能进生产代码。
     */
    private static final class EcSigner implements ArchiveSigner {

        private final KeyPair pair;

        EcSigner() throws Exception {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            this.pair = gen.generateKeyPair();
        }

        @Override
        public String sign(String payload) {
            try {
                Signature s = Signature.getInstance("SHA256withECDSA");
                s.initSign(pair.getPrivate());
                s.update((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
                return hex(s.sign());
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        public boolean verify(String payload, String sig) {
            try {
                Signature s = Signature.getInstance("SHA256withECDSA");
                s.initVerify(pair.getPublic());
                s.update((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
                return s.verify(unhex(sig));
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        public String id() {
            return "test-ec-v1";
        }

        private static String hex(byte[] raw) {
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        }

        private static byte[] unhex(String text) {
            int len = text.length() / 2;
            byte[] out = new byte[len];
            for (int i = 0; i < len; i++) {
                out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        }
    }
}
