# HG Apple CMS V10 Bridge（Cloudflare Workers）

将 `hghg-src`（`dx150-edge-v1` 加密协议 + AES-128-CBC 加密封面）转换为标准 **Apple CMS V10** 点播接口，可直接接入 **LibreTV-Android**、LibreTV Web 或 TVBox，无需改动客户端代码。

## 核心能力

- **零依赖 Web Crypto 原生实现**：使用 Cloudflare Workers 内置 `crypto.subtle` 完成 `ECDH P-256 + HKDF-SHA256 + AES-256-GCM` 握手与加解密，并在 Isolate 内复用会话。
- **多线路自动回退**：内置官网与备用镜像线路，单线路失败自动切换。
- **封面自动解密缓存**：`/img?url=...` 自动用 AES-128-CBC 解密封面并写入 Cloudflare Edge Cache（缓存 24 小时），解决客户端封面裂图。
- **分集按需解析**：详情接口不会一次性请求所有分集；实际播放时访问 `/play/:id/:ep.m3u8` 再按需解析并默认 `302` 跳转到真实 HLS 流（不消耗 Worker 视频带宽）。

---

## 部署方式

### 方式一：Cloudflare 网页后台直接粘贴（最简单）

1. 登录 [Cloudflare Dashboard](https://dash.cloudflare.com/) → **Workers & Pages** → **Create** → **Create Worker**。
2. 点击 **Deploy** 后，点击 **Edit code**。
3. 将 [`src/index.js`](./src/index.js) 的全部内容完整粘贴覆盖，点击 **Deploy** 即可。
4. （可选）在 Worker 的 **Settings → Variables and Secrets** 中添加 `ACCESS_TOKEN` 防止被他人盗用，并绑定你自己的自定义域名（国内访问 `*.workers.dev` 通常需要自定义域名）。

### 方式二：Wrangler CLI 部署

```bash
cd cf-worker/hg-cms-bridge
npm install
npx wrangler login
npx wrangler deploy
```

如需设置访问令牌（推荐）：

```bash
npx wrangler secret put ACCESS_TOKEN
```

---

## 部署验证

部署完成后，在浏览器打开以下地址检查（把 `your-domain.com` 换成你的 Worker 域名）：

1. 健康检查：`https://your-domain.com/health`（看到 `"ok": true` 即正常）
2. 接口测试：`https://your-domain.com/api.php/provide/vod?ac=list&pg=1`
3. 搜索测试：`https://your-domain.com/api.php/provide/vod?ac=videolist&wd=短剧&pg=1`

---

## 接入 LibreTV-Android

1. 打开 **LibreTV-Android** → **设置** → **点播源管理** → **添加点播源**：
   - **名称**：例如 `黄果短剧`
   - **接口地址**：
     - 未设令牌：`https://your-domain.com/api.php/provide/vod`
     - 已设令牌：`https://your-domain.com/api.php/provide/vod?token=你的ACCESS_TOKEN`
2. **重要提示**：
   - 该来源为成人向内容，如在设置中标记为成人源，请先在 **设置** 中关闭「**过滤成人内容**」，否则搜索时会被自动跳过。
   - 若播放个别线路遇到问题，可在 Cloudflare 环境变量中将 `PLAY_MODE` 设为 `proxy`（由 Worker 代理返回 `.m3u8` 文本，分片仍直连 CDN）。
