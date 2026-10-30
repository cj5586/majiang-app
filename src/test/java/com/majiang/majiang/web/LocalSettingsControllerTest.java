package com.majiang.majiang.web;

import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** 本机设置存档：存下去、读回来，出牌时限这类数值不能变 */
public class LocalSettingsControllerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void saveThenLoadKeepsTurnSeconds() throws Exception {
        File file = new File(tmp.getRoot(), "local-settings.json");
        LocalSettingsController c = new LocalSettingsController(file.toPath());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("turnSeconds", 30);
        body.put("allowChi", true);
        body.put("theme", "sea");

        Map<String, Object> saved = c.save(body);
        Assert.assertEquals(Boolean.TRUE, saved.get("success"));
        Assert.assertTrue("设置文件应该写到磁盘上", file.isFile());

        Map<String, Object> loaded = c.load();
        Assert.assertEquals(Boolean.TRUE, loaded.get("success"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) loaded.get("data");
        Assert.assertEquals("出牌时限要原样读回来", 30, data.get("turnSeconds"));
        Assert.assertEquals(Boolean.TRUE, data.get("allowChi"));
        Assert.assertEquals("sea", data.get("theme"));
    }

    @Test
    public void loadWithoutFileReturnsEmpty() throws Exception {
        LocalSettingsController c = new LocalSettingsController(
                new File(tmp.getRoot(), "never-written.json").toPath());
        Map<String, Object> loaded = c.load();
        Assert.assertEquals(Boolean.TRUE, loaded.get("success"));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) loaded.get("data");
        Assert.assertTrue("没存过就是空设置，不能报错", data.isEmpty());
    }

    @Test
    public void emptyBodyIsRejected() {
        LocalSettingsController c = new LocalSettingsController(
                new File(tmp.getRoot(), "x.json").toPath());
        Map<String, Object> r = c.save(null);
        Assert.assertEquals(Boolean.FALSE, r.get("success"));
    }
}
