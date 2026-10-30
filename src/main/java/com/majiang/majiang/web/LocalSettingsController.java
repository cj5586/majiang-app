package com.majiang.majiang.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本机设置存档：把「出牌时限 / 规则开关 / 主题」这些存在服务端的一份文件里。
 * <p>
 * 为什么不能只靠浏览器 localStorage：APK 里页面跑在 http://127.0.0.1:8888，
 * 这个端口被占用时会顺延到 8889，origin 一变 localStorage 就是空的，
 * 玩家就会觉得「我设的 30 秒又变回 15 秒了」。存文件跟 origin 无关，换端口也读得到。
 *
 * @author PC
 */
@RestController
@RequestMapping("/api/local")
public class LocalSettingsController {

    private static final Logger log = LoggerFactory.getLogger(LocalSettingsController.class);

    /** 桌面版存到用户目录，跟机器绑定；多个房间共用同一份 */
    private static final Path DEFAULT_FILE = Paths.get(System.getProperty("user.home"), ".majiang-app",
            "local-settings.json");

    private final Path file;
    private final ObjectMapper mapper = new ObjectMapper();

    public LocalSettingsController() {
        this(DEFAULT_FILE);
    }

    /** 测试用：换一个存档路径，别动玩家真实的设置文件 */
    LocalSettingsController(Path file) {
        this.file = file;
    }

    @GetMapping("/settings")
    public Map<String, Object> load() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        Map<String, Object> data = new LinkedHashMap<>();
        if (Files.isRegularFile(file)) {
            try {
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                Map<?, ?> saved = mapper.readValue(text, Map.class);
                for (Map.Entry<?, ?> e : saved.entrySet()) {
                    data.put(String.valueOf(e.getKey()), e.getValue());
                }
            } catch (IOException e) {
                // 存档坏了就当没存过，不能让首页因为一个坏文件打不开
                log.warn("本机设置读取失败：{}", file, e);
            }
        }
        out.put("data", data);
        return out;
    }

    @PostMapping("/settings")
    public Map<String, Object> save(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (body == null) {
            out.put("success", false);
            out.put("message", "没有收到设置内容");
            return out;
        }
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(file, mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            log.warn("本机设置写入失败：{}", file, e);
            out.put("success", false);
            out.put("message", "设置保存失败：" + e.getMessage());
            return out;
        }
        out.put("success", true);
        out.put("data", body);
        return out;
    }
}
