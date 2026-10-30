package com.majiang.majiang.web;

import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 文档接口：规则说明和变更日志都直接返回项目根目录的 Markdown 原文，前端自己渲染。
 * 文档只维护一份（README.md / CHANGELOG.md），改文档不用改代码。
 * @author PC
 */
@RestController
public class RulesController {

    /** classpath 里的 README（maven 打包时会拷到 static/README.md） */
    private static final String PACKED_RULES = "static/README.md";
    /** classpath 里的变更日志（maven 打包时会拷到 static/CHANGELOG.md） */
    private static final String PACKED_CHANGELOG = "static/CHANGELOG.md";

    @GetMapping(value = "/api/rules", produces = "text/markdown;charset=UTF-8")
    public String rules() throws IOException {
        return readDoc(PACKED_RULES, "README.md",
                "# 规则暂不可用\n\n没找到 README.md，请检查服务端文件是否完整。");
    }

    /** 变更日志：首页「更新日志」直接展示这份文档 */
    @GetMapping(value = "/api/changelog", produces = "text/markdown;charset=UTF-8")
    public String changelog() throws IOException {
        return readDoc(PACKED_CHANGELOG, "CHANGELOG.md",
                "# 变更日志暂不可用\n\n没找到 CHANGELOG.md，请检查服务端文件是否完整。");
    }

    /**
     * 先读打包进 classpath 的副本，读不到再回退读项目根目录的同名文件
     * （IDE 里直接跑主类时不会走 maven 资源拷贝）。
     */
    private static String readDoc(String packed, String devFile, String fallback) throws IOException {
        ClassPathResource resource = new ClassPathResource(packed);
        if (resource.exists()) {
            try (InputStream in = resource.getInputStream()) {
                return readAll(in);
            }
        }
        Path dev = Paths.get(devFile);
        if (Files.isRegularFile(dev)) {
            return new String(Files.readAllBytes(dev), StandardCharsets.UTF_8);
        }
        return fallback;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
