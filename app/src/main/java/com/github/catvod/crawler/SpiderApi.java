package com.github.catvod.crawler;

import com.google.gson.JsonArray;

/**
 * 部分魔改 TVBox 爬虫引用的 SpiderApi 宿主接口桩。
 */
public interface SpiderApi {

    String getAddress(boolean local);

    String getPort();

    void log(String msg);

    String multiReq(JsonArray array);

    String webParse(String url, String flag);
}
