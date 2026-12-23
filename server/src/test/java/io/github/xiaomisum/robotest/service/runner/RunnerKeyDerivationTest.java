package io.github.xiaomisum.robotest.service.runner;

import org.junit.jupiter.api.Test;

import java.security.PublicKey;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 回归：BC 的 Ed25519 公钥 getEncoded() 返回 32 字节裸密钥，必须转成 X.509 SubjectPublicKeyInfo
 * 才能被 KeyFactory 解析；否则任何已保存配置加载时都会因公钥派生失败被判定为未配置（configured=false）。
 */
class RunnerKeyDerivationTest {

    @Test
    void generatedPrivateKeyParsesToKeyPairAndPublicKey() {
        String[] pair = RunnerCredentialIssuer.generateEd25519KeyPair();
        assertNotNull(AiRunnerConfigService.parseKeyPair(pair[0]),
                "parseKeyPair 应能从 PKCS8 私钥派生密钥对");
        PublicKey publicKey = RunnerCredentialIssuer.publicKeyOf(pair[0]);
        assertNotNull(publicKey, "publicKeyOf 应能派生公钥");
        assertArrayEquals(Base64.getDecoder().decode(pair[1]), publicKey.getEncoded(),
                "派生公钥须与生成时公钥一致（X.509 编码）");
    }
}
