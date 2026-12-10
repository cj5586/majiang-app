package com.majiang.app.security;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

/**
 * AndroidKeyStore 里的 EC 私钥签名器（BUG-057）。
 *
 * <p>私钥由系统 Keystore/TEE 生成并保管，{@code getEncoded()} 永远抛异常——
 * 反编译拿盐、读证书指纹和 ANDROID_ID 都算不出它，改过分的文件也没法自造签名。
 *
 * <p>先用 HMAC 试过一版，部分机型 Keystore 没有 HmacSHA256 的 Mac 实现
 * （{@code no such algorithm: HmacSHA256 for provider AndroidKeyStore}），
 * 所以换成 Keystore 支持最普遍的 EC（secp256r1）+ SHA256withECDSA：私钥同样不可导出，
 * 公钥随证书可取出来验签。签名长度不固定（DER 编码），所以 {@link ArchiveSigner}
 * 用 verify 而不是「重算一遍比对」。
 *
 * <p>失败（Keystore 异常、密钥被清）时 {@link #create()} 返回 null，
 * 由 {@link Integrity} 回退到 {@link HmacSigner}，保证 App 还能用。
 *
 * @author PC
 */
public final class KeystoreSigner implements ArchiveSigner {

    private static final String PROVIDER = "AndroidKeyStore";

    /**
     * 别名固定：Keystore 是系统级的，卸载重装不会自动删（清数据/恢复出厂会）
     */
    private static final String ALIAS = "mj-archive-ec-v1";

    /**
     * 算法名：EC + SHA-256
     */
    private static final String ALG = "SHA256withECDSA";

    private final PrivateKey priv;
    private final PublicKey pub;

    /**
     * 用系统密钥库里的一对公私钥建签名器，外部只能走工厂方法拿实例。
     *
     * @param priv 私钥（签名用）
     * @param pub  公钥（校验用）
     */
    /**
     * 用系统密钥库里的一对公私钥建签名器，外部只能走工厂方法拿实例。
     *
     * @param priv 私钥（签名用）
     * @param pub  公钥（校验用）
     */
    private KeystoreSigner(PrivateKey priv, PublicKey pub) {
        this.priv = priv;
        this.pub = pub;
    }

    /**
     * 取（没有就生成）Keystore 里的签名密钥对，并用一次探针签名确认真的能用。
     *
     * @return 可用的签名器；这台机器上用不了返回 null
     */
    public static KeystoreSigner create() {
        try {
            KeyStore ks = KeyStore.getInstance(PROVIDER);
            ks.load(null);
            PrivateKey priv = null;
            PublicKey pub = null;
            if (ks.containsAlias(ALIAS) && ks.getCertificate(ALIAS) != null) {
                priv = (PrivateKey) ks.getKey(ALIAS, null);
                pub = ks.getCertificate(ALIAS).getPublicKey();
            }
            if (priv == null || pub == null) {
                KeyPairGenerator gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER);
                gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .build());
                KeyPair pair = gen.generateKeyPair();
                priv = pair.getPrivate();
                pub = pair.getPublic();
            }
            KeystoreSigner signer = new KeystoreSigner(priv, pub);
            // 探针：有的机型能生成密钥但 Signature 初始化失败，这里先试一次
            String probe = signer.sign("probe");
            if (probe == null || !signer.verify("probe", probe)) {
                return null;
            }
            return signer;
        } catch (Throwable throwable) {
            Log.w("KeystoreSigner", "create failed: " + throwable);
            return null;
        }
    }

    @Override
    public String id() {
        return "keystore-ec-v1";
    }

    @Override
    public String sign(String payload) {
        try {
            Signature signature = Signature.getInstance(ALG);
            signature.initSign(priv);
            signature.update((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
            byte[] raw = signature.sign();
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte dataByte : raw) {
                sb.append(Character.forDigit((dataByte >> 4) & 0xF, 16));
                sb.append(Character.forDigit(dataByte & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable throwable) {
            Log.w("KeystoreSigner", "sign failed: " + throwable);
            return null;
        }
    }

    @Override
    public boolean verify(String payload, String sig) {
        if (sig == null || sig.length() < 32 || sig.length() > 2048 || (sig.length() & 1) != 0) {
            return false;
        }
        try {
            byte[] raw = new byte[sig.length() / 2];
            for (int index = 0; index < raw.length; index++) {
                raw[index] = (byte) Integer.parseInt(sig.substring(index * 2, index * 2 + 2), 16);
            }
            Signature signature = Signature.getInstance(ALG);
            signature.initVerify(pub);
            signature.update((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
            return signature.verify(raw);
        } catch (Throwable throwable) {
            return false;
        }
    }
}
