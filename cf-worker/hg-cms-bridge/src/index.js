/**
 * Cloudflare Worker: 黄果短剧 (hg.json / dx150-edge-v1) -> Apple CMS V10 桥接服务
 *
 * 零外部依赖，既可通过 Wrangler 部署，也可直接复制粘贴到 Cloudflare Dashboard Workers 编辑器。
 *
 * 暴露路由：
 *   - GET /api.php/provide/vod?ac=list&pg=1                     分类与最新列表（兼容测活）
 *   - GET /api.php/provide/vod?ac=videolist&wd=关键词&pg=1       关键词搜索
 *   - GET /api.php/provide/vod?ac=videolist&ids=12              影片详情与分集
 *   - GET /api.php/provide/vod?ac=videolist&t=1&pg=1            按分类拉取列表
 *   - GET /play/:id/:ep.m3u8  (或 :ep-hevc.m3u8)                按需解析播放地址（默认 302 跳转，?proxy=1 代理 m3u8）
 *   - GET /img?url=<encoded_url>                                自动解密 AES-128-CBC 封面图并缓存
 *   - GET /health                                               健康检查与当前活跃线路
 *
 * 可选环境变量（wrangler.toml 或 CF Dashboard -> Settings -> Variables）：
 *   - HG_ORIGINS   : 逗号分隔的上游域名列表（默认内置官网与镜像自动回退）
 *   - PLAY_MODE    : "redirect"（默认，302 直连 CDN 省流量）或 "proxy"（代理 m3u8 文本）
 *   - ACCESS_TOKEN : 若设置，则所有接口需携带 ?token=<ACCESS_TOKEN>
 *   - IMG_KEY      : 封面 AES-128-CBC 密钥（默认 f5d965df75336270）
 *   - IMG_IV       : 封面 AES-128-CBC IV（默认 97b60394abc2fbe1）
 */

const PROTOCOL = "dx150-edge-v1";
const DEFAULT_UA =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

const DEFAULT_ORIGINS = [
  "https://huangguoai.com",
  "https://d2f1636icqru0f.cloudfront.net",
  "https://d2prlw64zv3q3a.cloudfront.net",
  "https://thu.yvpasnlo.cc",
  "https://pku.yixwiihcd.cc",
  "https://huangguodrama.io",
];

const DEFAULT_IMG_KEY = "f5d965df75336270";
const DEFAULT_IMG_IV = "97b60394abc2fbe1";

const CATEGORIES = [
  { type_id: 1, type_name: "短剧", slug: "ai-duanju" },
  { type_id: 2, type_name: "漫剧", slug: "ai-manju" },
  { type_id: 3, type_name: "原创", slug: "original" },
  { type_id: 4, type_name: "热门", slug: "recommend" },
  { type_id: 5, type_name: "最新", slug: "newest" },
];

// Isolate 级内存缓存（同一 Worker 实例复用 ECDH 会话与活跃线路，降低子请求数）
const sessionCache = new Map(); // key: `${origin}:${scope}` -> session
let activeOrigin = null;
let cachedImgKeyPromise = null;
let cachedImgKeyRaw = null;

// ==================== 基础编码与加密工具 ====================

const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder();

function nowSec() {
  return Math.floor(Date.now() / 1000);
}

function bytesToB64(bytes) {
  let bin = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    bin += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(bin);
}

function bytesToB64Url(bytes) {
  return bytesToB64(bytes).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function utf8ToB64(str) {
  return bytesToB64(textEncoder.encode(str));
}

function b64ToBytes(str) {
  const norm = String(str || "").replace(/-/g, "+").replace(/_/g, "/");
  const pad = norm.length % 4 === 0 ? "" : "=".repeat(4 - (norm.length % 4));
  const bin = atob(norm + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

function nonceBytes(seq) {
  return new Uint8Array([
    0, 0, 0, 0,
    0, 0, 0, 0,
    (seq >>> 24) & 255,
    (seq >>> 16) & 255,
    (seq >>> 8) & 255,
    seq & 255,
  ]);
}

function sortQuery(pathWithQuery) {
  const idx = pathWithQuery.indexOf("?");
  if (idx < 0) return pathWithQuery;
  const pathname = pathWithQuery.slice(0, idx);
  const q = pathWithQuery.slice(idx + 1);
  if (!q) return pathname;
  const pairs = q
    .split("&")
    .filter(Boolean)
    .map((p) => {
      const eq = p.indexOf("=");
      return eq < 0 ? [p, ""] : [p.slice(0, eq), p.slice(eq + 1)];
    });
  pairs.sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : 0));
  return `${pathname}?${pairs.map(([k, v]) => (v ? `${k}=${v}` : k)).join("&")}`;
}

function getOrigins(env) {
  const raw = env?.HG_ORIGINS || env?.HG_ORIGIN || "";
  const custom = raw
    .split(",")
    .map((s) => s.trim().replace(/\/+$/, ""))
    .filter((s) => /^https?:\/\//i.test(s));
  const list = custom.length ? [...custom, ...DEFAULT_ORIGINS] : [...DEFAULT_ORIGINS];
  const deduped = [...new Set(list)];
  if (activeOrigin && deduped.includes(activeOrigin)) {
    return [activeOrigin, ...deduped.filter((u) => u !== activeOrigin)];
  }
  return deduped;
}

async function fetchWithTimeout(url, init = {}, timeoutMs = 9000) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: ctrl.signal });
  } finally {
    clearTimeout(timer);
  }
}

// ==================== dx150-edge-v1 加密协议客户端 ====================

function isValidSession(s) {
  return Boolean(s && s.sid && s.reqKey && s.resKey && s.expiresAt > nowSec() + 12 && s.seq < 15000);
}

function isSessionDeadError(code) {
  return /^(?:session_expired|expired_session|unknown_session|session_not_found|invalid_session|session_invalid|invalid_sid|unknown_sid|sid_not_found|invalid_kid|unknown_kid|key_expired)$/.test(
    code
  );
}

function isReplayEdgeError(code) {
  return Boolean(code) && (code.includes("replay") || code.includes("seq"));
}

function isNonRetryableEdgeError(code) {
  return /^(?:rate_limited|too_many_requests|internal_error|service_unavailable|bad_gateway|gateway_timeout)$/.test(
    code
  );
}

function unwrapApiBody(status, bodyText) {
  if (status === 401) throw new Error("HTTP 401");
  const trimmed = String(bodyText || "").trim();
  if (status < 200 || status >= 300) {
    let parsed = null;
    try {
      parsed = JSON.parse(trimmed || "{}");
    } catch (_) {
      // non-json
    }
    const msg = parsed && (parsed.msg || parsed.message || parsed.error);
    throw new Error(msg ? `HTTP ${status}: ${msg}` : `HTTP ${status}`);
  }
  if (!trimmed) return null;
  const parsed = JSON.parse(trimmed);
  if (parsed === null) return null;
  if (parsed && typeof parsed === "object" && parsed.status === 1) {
    return "data" in parsed ? parsed.data : null;
  }
  const msg = parsed && typeof parsed === "object" && (parsed.msg || parsed.message || parsed.error);
  throw new Error(msg && String(msg).trim() ? String(msg).trim() : "上游接口返回失败");
}

async function handshake(origin, scope, persist = true, timeoutMs = 8000) {
  const endpoint = `${origin}/api/${scope}/request`;
  const kp = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]);
  const rawPub = new Uint8Array(await crypto.subtle.exportKey("raw", kp.publicKey));
  const clientPub = bytesToB64Url(rawPub);

  const resp = await fetchWithTimeout(
    endpoint,
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
        Referer: `${origin}/`,
        "User-Agent": DEFAULT_UA,
      },
      body: JSON.stringify({ v: 1, type: "hello", client_pub: clientPub }),
    },
    timeoutMs
  );

  if (resp.status === 404 || resp.status === 405) {
    const err = new Error(`HTTP ${resp.status}`);
    err.legacyFallback = true;
    throw err;
  }
  const text = await resp.text();
  if (!resp.ok) throw new Error(`Handshake HTTP ${resp.status}: ${text.slice(0, 120)}`);

  const h = JSON.parse(text);
  if (h.v !== 1 || h.type !== "hello" || !h.server_pub || !h.salt) {
    throw new Error("加密握手响应格式无效");
  }

  const serverPubBytes = b64ToBytes(h.server_pub);
  const saltBytes = b64ToBytes(h.salt);
  const serverKey = await crypto.subtle.importKey(
    "raw",
    serverPubBytes,
    { name: "ECDH", namedCurve: "P-256" },
    false,
    []
  );
  const sharedBits = await crypto.subtle.deriveBits({ name: "ECDH", public: serverKey }, kp.privateKey, 256);
  const hkdfKey = await crypto.subtle.importKey("raw", sharedBits, "HKDF", false, ["deriveKey"]);

  const info = `${PROTOCOL}\n${scope}\n${h.site}\n${h.kid}\n${h.sid}`;
  const [reqKey, resKey] = await Promise.all([
    crypto.subtle.deriveKey(
      { name: "HKDF", hash: "SHA-256", salt: saltBytes, info: textEncoder.encode(`${info}\nreq`) },
      hkdfKey,
      { name: "AES-GCM", length: 256 },
      false,
      ["encrypt"]
    ),
    crypto.subtle.deriveKey(
      { name: "HKDF", hash: "SHA-256", salt: saltBytes, info: textEncoder.encode(`${info}\nres`) },
      hkdfKey,
      { name: "AES-GCM", length: 256 },
      false,
      ["decrypt"]
    ),
  ]);

  const localNow = nowSec();
  const sess = {
    info,
    kid: h.kid,
    sid: h.sid,
    reqKey,
    resKey,
    clockOffset: Number(h.server_time || localNow) - localNow,
    expiresAt: localNow + Math.max(30, Number(h.expires_at || localNow + 300) - Number(h.server_time || localNow)),
    seq: 0,
  };
  if (persist) {
    sessionCache.set(`${origin}:${scope}`, sess);
  }
  return sess;
}

async function legacyEdgeCall(origin, envelope, timeoutMs = 8000) {
  const resp = await fetchWithTimeout(
    `${origin}/api/edge/request`,
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
        Referer: `${origin}/`,
        "User-Agent": DEFAULT_UA,
      },
      body: JSON.stringify(envelope),
    },
    timeoutMs
  );
  return unwrapApiBody(resp.status, await resp.text());
}

async function edgeCallOnOrigin(origin, scope, method, pathWithQuery, bodyObj = null, timeoutMs = 8500) {
  const endpoint = `${origin}/api/${scope}/request`;
  const finalPath = scope === "public" ? sortQuery(pathWithQuery) : pathWithQuery;
  const hasBody = bodyObj !== undefined && bodyObj !== null;
  const envelope = {
    method,
    path: finalPath,
    body: hasBody ? utf8ToB64(JSON.stringify(bodyObj)) : "",
    content_type: hasBody ? "application/json" : "",
  };

  // public GET 快速明文 JSON 通道
  if (scope === "public" && method === "GET" && !hasBody) {
    const pubResp = await fetchWithTimeout(
      endpoint,
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "application/json",
          "X-HG-Public-JSON": "1",
          Referer: `${origin}/`,
          "User-Agent": DEFAULT_UA,
        },
        body: JSON.stringify(envelope),
      },
      timeoutMs
    );
    if (pubResp.status === 404 || pubResp.status === 405) {
      return legacyEdgeCall(origin, envelope, timeoutMs);
    }
    const pubText = await pubResp.text();
    const hasPubHdr = pubResp.headers.get("x-hg-public-json") === "1";
    let shouldFallbackCrypto = false;
    if (pubResp.status === 400 && !hasPubHdr) {
      try {
        const errJson = JSON.parse(pubText || "{}");
        if (errJson && (errJson.error === "invalid_request" || errJson.error === "unsupported_version")) {
          shouldFallbackCrypto = true;
        }
      } catch (_) {
        // ignore
      }
    }
    if (!shouldFallbackCrypto) {
      return unwrapApiBody(pubResp.status, pubText);
    }
  }

  // 加密通道（带自动重试 & 并发防重放降级为临时会话）
  const cacheKey = `${origin}:${scope}`;
  let nextMode = "cached";

  for (let attempt = 0; attempt < 3; attempt += 1) {
    let sess;
    let persisted = false;
    try {
      if (nextMode === "cached") {
        const cached = sessionCache.get(cacheKey);
        sess = isValidSession(cached) ? cached : await handshake(origin, scope, true, timeoutMs);
        persisted = true;
      } else if (nextMode === "refresh") {
        sess = await handshake(origin, scope, true, timeoutMs);
        persisted = true;
      } else {
        sess = await handshake(origin, scope, false, timeoutMs);
        persisted = false;
      }
    } catch (e) {
      if (e && e.legacyFallback) {
        return legacyEdgeCall(origin, envelope, timeoutMs);
      }
      throw e;
    }

    sess.seq += 1;
    const seq = sess.seq;
    const ts = nowSec() + sess.clockOffset;
    const iv = nonceBytes(seq);

    const packet = { request: envelope };
    const ctBuf = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv, additionalData: textEncoder.encode(`${sess.info}\nreq\n${seq}\n${ts}`) },
      sess.reqKey,
      textEncoder.encode(JSON.stringify(packet))
    );

    const resp = await fetchWithTimeout(
      endpoint,
      {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Accept: "application/json",
          Referer: `${origin}/`,
          "User-Agent": DEFAULT_UA,
        },
        body: JSON.stringify({
          v: 1,
          type: "call",
          kid: sess.kid,
          sid: sess.sid,
          seq,
          ts,
          ciphertext: bytesToB64Url(new Uint8Array(ctBuf)),
        }),
      },
      timeoutMs
    );

    if (resp.status === 404 || resp.status === 405) {
      return legacyEdgeCall(origin, envelope, timeoutMs);
    }

    const respText = await resp.text();
    if (!resp.ok) {
      let errJson = null;
      try {
        errJson = JSON.parse(respText);
      } catch (_) {
        // ignore
      }
      const errCode = String(errJson?.error || "").trim().toLowerCase();
      const isProtocolStatus = resp.status === 400 || resp.status === 401 || resp.status === 403;
      const isReplay409 = resp.status === 409 && isReplayEdgeError(errCode);
      if (attempt < 2 && !isNonRetryableEdgeError(errCode) && (isProtocolStatus || isReplay409)) {
        if (isSessionDeadError(errCode)) {
          if (persisted && sessionCache.get(cacheKey)?.sid === sess.sid) sessionCache.delete(cacheKey);
          nextMode = "refresh";
        } else {
          nextMode = "ephemeral";
        }
        continue;
      }
      const errMsg = errJson?.error || errJson?.msg || errJson?.message;
      throw new Error(errMsg ? `HTTP ${resp.status}: ${errMsg}` : `HTTP ${resp.status}`);
    }

    const resEnv = JSON.parse(respText);
    if (resEnv.error) {
      const envErrCode = String(resEnv.error).trim().toLowerCase();
      if (attempt < 2 && !isNonRetryableEdgeError(envErrCode)) {
        if (isSessionDeadError(envErrCode)) {
          if (persisted && sessionCache.get(cacheKey)?.sid === sess.sid) sessionCache.delete(cacheKey);
          nextMode = "refresh";
        } else {
          nextMode = "ephemeral";
        }
        continue;
      }
      throw new Error(`HTTP 400: ${resEnv.error}`);
    }

    if (
      resEnv.v !== 1 ||
      resEnv.type !== "result" ||
      resEnv.sid !== sess.sid ||
      resEnv.kid !== sess.kid ||
      resEnv.seq !== seq ||
      resEnv.ts !== ts
    ) {
      if (attempt < 2) {
        nextMode = "ephemeral";
        continue;
      }
      if (persisted && sessionCache.get(cacheKey)?.sid === sess.sid) sessionCache.delete(cacheKey);
      throw new Error("加密响应不匹配");
    }

    const ptBuf = await crypto.subtle.decrypt(
      { name: "AES-GCM", iv, additionalData: textEncoder.encode(`${sess.info}\nres\n${seq}\n${ts}`) },
      sess.resKey,
      b64ToBytes(resEnv.ciphertext)
    );
    const inner = JSON.parse(textDecoder.decode(ptBuf));
    const noBody =
      method === "HEAD" || inner.status === 204 || inner.status === 205 || inner.status === 304 || !inner.body;
    const bodyText = noBody ? "" : textDecoder.decode(b64ToBytes(inner.body));
    return unwrapApiBody(inner.status, bodyText);
  }

  throw new Error("加密接口重试失败");
}

async function edgeCall(env, scope, method, pathWithQuery, bodyObj = null) {
  const origins = getOrigins(env);
  let lastErr = null;
  for (const origin of origins) {
    try {
      const data = await edgeCallOnOrigin(origin, scope, method, pathWithQuery, bodyObj);
      activeOrigin = origin;
      return { data, origin };
    } catch (err) {
      lastErr = err;
    }
  }
  throw lastErr || new Error("所有上游线路均不可用");
}

// ==================== Apple CMS V10 数据转换 ====================

function buildTokenSuffix(env, leadingAmp = true) {
  const token = String(env?.ACCESS_TOKEN || "").trim();
  if (!token) return "";
  return `${leadingAmp ? "&" : "?"}token=${encodeURIComponent(token)}`;
}

function makeProxyCoverUrl(rawCover, upstreamOrigin, workerOrigin, env) {
  if (!rawCover || typeof rawCover !== "string") return "";
  const trimmed = rawCover.trim();
  if (!trimmed) return "";
  let full = trimmed;
  if (trimmed.startsWith("//")) full = `https:${trimmed}`;
  else if (trimmed.startsWith("/")) full = `${upstreamOrigin}${trimmed}`;
  if (!/^https?:\/\//i.test(full)) return "";
  return `${workerOrigin}/img?url=${encodeURIComponent(full)}${buildTokenSuffix(env, true)}`;
}

function formatRemarks(item) {
  const epCount = Number(item?.episode_count || item?.total_episodes || 0);
  if (epCount > 0) {
    return item?.is_finished ? `全${epCount}集` : `更新至${epCount}集`;
  }
  if (item?.score) return `${item.score}分`;
  return "";
}

function resolveTypeName(item, fallbackType = "短剧") {
  const bc = Array.isArray(item?.breadcrumb) ? item.breadcrumb[0]?.name : "";
  if (bc && typeof bc === "string") return bc.trim();
  const tags = Array.isArray(item?.tags) ? item.tags.filter((t) => typeof t === "string" && t.trim()) : [];
  if (tags.length) return tags[0].trim();
  return fallbackType;
}

function mapSummaryToCms(item, upstreamOrigin, workerOrigin, env, fallbackType = "短剧") {
  const id = String(item?.id ?? item?.video_id ?? "");
  const createdAt = String(item?.created_at || "");
  const year = /^\d{4}/.test(createdAt) ? createdAt.slice(0, 4) : "";
  const authorName = item?.author?.name || item?.author?.nickname || "";
  const actors = Array.isArray(item?.actors)
    ? item.actors.map((a) => (typeof a === "string" ? a : a?.name || "")).filter(Boolean).join(",")
    : "";

  return {
    vod_id: id,
    vod_name: String(item?.title || "").trim(),
    type_id: 1,
    type_name: resolveTypeName(item, fallbackType),
    vod_en: "",
    vod_time: createdAt,
    vod_remarks: formatRemarks(item),
    vod_play_from: "hgm3u8",
    vod_pic: makeProxyCoverUrl(item?.cover, upstreamOrigin, workerOrigin, env),
    vod_year: year,
    vod_area: "中国大陆",
    vod_director: authorName,
    vod_actor: actors,
    vod_content: String(item?.description || "").trim(),
  };
}

function mapDetailToCms(data, videoId, upstreamOrigin, workerOrigin, env) {
  const base = mapSummaryToCms(data, upstreamOrigin, workerOrigin, env);
  base.vod_id = String(data?.id ?? videoId);

  // 构造分集编号列表（仅用简洁集数名，避免上游剧情简介破坏 $ / # 分隔符）
  let epNums = [];
  if (Array.isArray(data?.episodes) && data.episodes.length > 0) {
    epNums = data.episodes
      .map((e, idx) => Number(e?.ep_num ?? idx + 1))
      .filter((n) => Number.isFinite(n) && n > 0)
      .sort((a, b) => a - b);
  }
  if (!epNums.length) {
    const count = Math.max(1, Number(data?.episode_count || data?.total_episodes || 1));
    for (let i = 1; i <= count; i += 1) epNums.push(i);
  }
  epNums = [...new Set(epNums)];

  const tokenQuery = buildTokenSuffix(env, false);
  const playBase = `${workerOrigin}/play/${encodeURIComponent(base.vod_id)}`;
  const mainLine = epNums.map((n) => `第${n}集$${playBase}/${n}.m3u8${tokenQuery}`).join("#");
  const hevcLine = epNums.map((n) => `第${n}集$${playBase}/${n}-hevc.m3u8${tokenQuery}`).join("#");

  return {
    ...base,
    vod_play_from: "hgm3u8$$$hghevc",
    vod_play_url: `${mainLine}$$$${hevcLine}`,
  };
}

function extractPagination(data, fallbackPage, fallbackSize, itemCount) {
  const pg = data?.pagination || data?.meta || {};
  const page = Math.max(1, Number(pg.page ?? fallbackPage) || 1);
  const size = Math.max(1, Number(pg.size ?? pg.per_page ?? fallbackSize) || 20);
  const total = Math.max(itemCount, Number(pg.total ?? pg.total_count ?? itemCount) || itemCount);
  const pages = Math.max(1, Number(pg.pages ?? pg.total_pages ?? pg.last_page ?? Math.ceil(total / size)) || 1);
  return { page, pagecount: pages, limit: String(size), total };
}

// ==================== 路由处理：Apple CMS V10 ====================

async function handleCmsApi(url, env) {
  const workerOrigin = url.origin;
  const ac = (url.searchParams.get("ac") || "list").toLowerCase();
  const wd = (url.searchParams.get("wd") || "").trim();
  const idsRaw = (url.searchParams.get("ids") || "").trim();
  const tRaw = (url.searchParams.get("t") || "").trim();
  const pg = Math.max(1, parseInt(url.searchParams.get("pg") || "1", 10) || 1);
  const size = 20;

  // 1. 按 IDs 获取影片详情与分集
  if (idsRaw) {
    const ids = idsRaw
      .split(",")
      .map((s) => s.trim())
      .filter((s) => /^\d+$/.test(s))
      .slice(0, 10);

    if (!ids.length) {
      return jsonResponse({ code: 1, msg: "数据列表", page: 1, pagecount: 1, limit: "20", total: 0, list: [] });
    }

    const details = await Promise.all(
      ids.map(async (id) => {
        try {
          const { data, origin } = await edgeCall(env, "dynamic", "GET", `/api/videos/${id}`);
          if (!data || typeof data !== "object") return null;
          return mapDetailToCms(data, id, origin, workerOrigin, env);
        } catch (_) {
          return null;
        }
      })
    );
    const list = details.filter(Boolean);
    return jsonResponse({
      code: 1,
      msg: "数据列表",
      page: 1,
      pagecount: 1,
      limit: String(list.length || 20),
      total: list.length,
      list,
    });
  }

  // 2. 关键词搜索
  if (wd) {
    const { data, origin } = await edgeCall(
      env,
      "dynamic",
      "GET",
      `/api/search?q=${encodeURIComponent(wd)}&page=${pg}&size=${size}&type=video`
    );
    const items = Array.isArray(data?.items) ? data.items : [];
    const list = items.map((it) => mapSummaryToCms(it, origin, workerOrigin, env));
    const pageInfo = extractPagination(data, pg, size, list.length);
    return jsonResponse({
      code: 1,
      msg: "数据列表",
      ...pageInfo,
      list,
    });
  }

  // 3. 分类 / 列表（兼容 ac=list 测活与 ac=videolist&t=...）
  let upstreamPath = `/api/videos?page=${pg}&size=${size}`;
  let fallbackType = "短剧";
  if (tRaw) {
    const cat = CATEGORIES.find((c) => String(c.type_id) === tRaw || c.slug === tRaw);
    if (cat) {
      fallbackType = cat.type_name;
      if (cat.slug === "original") {
        upstreamPath = `/api/videos?is_original=1&page=${pg}&size=${size}&sort=new`;
      } else if (cat.slug === "recommend") {
        upstreamPath = `/api/videos?page=${pg}&size=${size}&sort=hot`;
      } else if (cat.slug === "newest") {
        upstreamPath = `/api/videos?page=${pg}&size=${size}&sort=new`;
      } else {
        upstreamPath = `/api/videos/category/${encodeURIComponent(cat.slug)}?page=${pg}&size=${size}`;
      }
    }
  }

  const { data, origin } = await edgeCall(env, "public", "GET", upstreamPath);
  const items = Array.isArray(data?.items) ? data.items : [];
  const list = items.map((it) => mapSummaryToCms(it, origin, workerOrigin, env, fallbackType));
  const pageInfo = extractPagination(data, pg, size, list.length);

  const payload = {
    code: 1,
    msg: "数据列表",
    ...pageInfo,
    list,
  };
  if (ac === "list") {
    payload.class = CATEGORIES.map(({ type_id, type_name }) => ({ type_id, type_name }));
  }
  return jsonResponse(payload);
}

// ==================== 路由处理：播放地址解析 ====================

function pickStreamUrl(pbData, preferHevc) {
  if (!pbData || typeof pbData !== "object") return "";
  const candidates = preferHevc
    ? [pbData.streams?.hevc, pbData.video_url_hevc, pbData.streams?.main, pbData.video_url]
    : [pbData.streams?.main, pbData.video_url, pbData.streams?.hevc, pbData.video_url_hevc];
  return candidates.find((u) => typeof u === "string" && /^https?:\/\//i.test(u.trim()))?.trim() || "";
}

function rewriteM3u8RelativeUrls(m3u8Text, baseM3u8Url) {
  const resolveUrl = (rel) => {
    try {
      return new URL(rel, baseM3u8Url).toString();
    } catch (_) {
      return rel;
    }
  };
  return m3u8Text
    .split(/\r?\n/)
    .map((line) => {
      const trimmed = line.trim();
      if (!trimmed) return line;
      if (trimmed.startsWith("#")) {
        return line.replace(/URI="([^"]+)"/g, (_, uri) => `URI="${resolveUrl(uri)}"`);
      }
      if (/^https?:\/\//i.test(trimmed)) return line;
      return resolveUrl(trimmed);
    })
    .join("\n");
}

async function handlePlay(url, env, videoId, epNum, preferHevc) {
  let pbData = null;
  let primaryErr = null;
  try {
    const res = await edgeCall(env, "playback", "POST", `/api/videos/${videoId}/episodes/${epNum}/playback`, {});
    pbData = res.data;
  } catch (err) {
    primaryErr = err;
  }

  let streamUrl = pickStreamUrl(pbData, preferHevc);
  if (!streamUrl) {
    try {
      const legacy = await edgeCall(env, "playback", "GET", `/api/videos/${videoId}/play?ep=${epNum}&page_texts=0`);
      streamUrl = pickStreamUrl(legacy.data, preferHevc);
      if (streamUrl) pbData = legacy.data;
    } catch (err) {
      if (!primaryErr) primaryErr = err;
    }
  }

  if (!streamUrl) {
    const reason = pbData?.lock_reason || pbData?.reason || pbData?.msg || primaryErr?.message || "未获取到播放地址";
    return jsonResponse({ code: 0, error: reason }, 404);
  }

  const shouldProxy =
    url.searchParams.get("proxy") === "1" || String(env?.PLAY_MODE || "").toLowerCase() === "proxy";

  if (!shouldProxy) {
    return new Response(null, {
      status: 302,
      headers: {
        Location: streamUrl,
        "Cache-Control": "no-store",
        ...corsHeaders(),
      },
    });
  }

  const reqHeaders = { "User-Agent": DEFAULT_UA };
  if (pbData?.cdn?.m3u8Enabled && pbData?.cdn?.authKey && pbData?.cdn?.authValue) {
    reqHeaders[pbData.cdn.authKey] = pbData.cdn.authValue;
  }
  const m3u8Resp = await fetchWithTimeout(streamUrl, { headers: reqHeaders }, 10000);
  if (!m3u8Resp.ok) {
    return jsonResponse({ code: 0, error: `拉取 M3U8 失败: HTTP ${m3u8Resp.status}` }, 502);
  }
  const rawM3u8 = await m3u8Resp.text();
  const rewritten = rewriteM3u8RelativeUrls(rawM3u8, m3u8Resp.url || streamUrl);
  return new Response(rewritten, {
    status: 200,
    headers: {
      "Content-Type": "application/vnd.apple.mpegurl; charset=utf-8",
      "Cache-Control": "no-store",
      ...corsHeaders(),
    },
  });
}

// ==================== 路由处理：封面图 AES-128-CBC 解密代理 ====================

function detectImageMime(bytes) {
  if (!bytes || bytes.length < 4) return null;
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) return "image/jpeg";
  // PNG: 89 50 4E 47
  if (bytes[0] === 0x89 && bytes[1] === 0x50 && bytes[2] === 0x4e && bytes[3] === 0x47) return "image/png";
  // GIF: 47 49 46 38
  if (bytes[0] === 0x47 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x38) return "image/gif";
  // WEBP: RIFF....WEBP
  if (
    bytes.length >= 12 &&
    bytes[0] === 0x52 && bytes[1] === 0x49 && bytes[2] === 0x46 && bytes[3] === 0x46 &&
    bytes[8] === 0x57 && bytes[9] === 0x45 && bytes[10] === 0x42 && bytes[11] === 0x50
  ) {
    return "image/webp";
  }
  return null;
}

function isDisallowedImageHost(hostname) {
  const h = String(hostname || "").toLowerCase();
  if (!h || h === "localhost" || h.endsWith(".local") || h.endsWith(".internal")) return true;
  if (h === "::1" || h.startsWith("[")) return true;
  if (/^(?:127\.|10\.|192\.168\.|169\.254\.|0\.|172\.(?:1[6-9]|2\d|3[01])\.)/.test(h)) return true;
  return false;
}

async function getImgCryptoKey(env) {
  const rawKey = String(env?.IMG_KEY || DEFAULT_IMG_KEY);
  if (!cachedImgKeyPromise || cachedImgKeyRaw !== rawKey) {
    cachedImgKeyRaw = rawKey;
    cachedImgKeyPromise = crypto.subtle.importKey(
      "raw",
      textEncoder.encode(rawKey),
      { name: "AES-CBC" },
      false,
      ["decrypt"]
    );
  }
  return cachedImgKeyPromise;
}

async function handleImageProxy(request, url, env, ctx) {
  const targetRaw = (url.searchParams.get("url") || "").trim();
  let targetUrl;
  try {
    targetUrl = new URL(targetRaw);
  } catch (_) {
    return new Response("Invalid image url", { status: 400, headers: corsHeaders() });
  }
  if ((targetUrl.protocol !== "https:" && targetUrl.protocol !== "http:") || isDisallowedImageHost(targetUrl.hostname)) {
    return new Response("Forbidden image host", { status: 403, headers: corsHeaders() });
  }

  // 命中 Cloudflare 边缘缓存直接返回
  const cache = typeof caches !== "undefined" ? caches.default : null;
  const cacheKey = new Request(url.toString(), { method: "GET" });
  if (cache) {
    const hit = await cache.match(cacheKey);
    if (hit) return hit;
  }

  const refererOrigin = activeOrigin || getOrigins(env)[0];
  const upstreamResp = await fetchWithTimeout(
    targetUrl.toString(),
    {
      headers: {
        Referer: `${refererOrigin}/`,
        "User-Agent": DEFAULT_UA,
      },
    },
    10000
  );
  if (!upstreamResp.ok) {
    return new Response(`Upstream image HTTP ${upstreamResp.status}`, {
      status: 502,
      headers: corsHeaders(),
    });
  }

  const rawBytes = new Uint8Array(await upstreamResp.arrayBuffer());
  if (!rawBytes.length || rawBytes.length > 10 * 1024 * 1024) {
    return new Response("Image size out of range", { status: 502, headers: corsHeaders() });
  }

  let outBytes = rawBytes;
  let mime = detectImageMime(rawBytes);

  // 未匹配常见图片魔数且长度为 16 字节倍数时，按 AES-128-CBC 解密
  if (!mime && rawBytes.length % 16 === 0) {
    try {
      const key = await getImgCryptoKey(env);
      const iv = textEncoder.encode(String(env?.IMG_IV || DEFAULT_IMG_IV));
      const decBuf = await crypto.subtle.decrypt({ name: "AES-CBC", iv }, key, rawBytes);
      const decBytes = new Uint8Array(decBuf);
      const decMime = detectImageMime(decBytes);
      if (decMime) {
        outBytes = decBytes;
        mime = decMime;
      }
    } catch (_) {
      // 若本身不是加密图，保留原始字节回退
    }
  }

  const response = new Response(outBytes, {
    status: 200,
    headers: {
      "Content-Type": mime || upstreamResp.headers.get("content-type") || "image/jpeg",
      "Cache-Control": "public, max-age=86400",
      ...corsHeaders(),
    },
  });

  if (cache && ctx && typeof ctx.waitUntil === "function") {
    ctx.waitUntil(cache.put(cacheKey, response.clone()));
  }
  return response;
}

// ==================== HTTP 响应与鉴权辅助 ====================

function corsHeaders() {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "GET, HEAD, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, Authorization",
  };
}

function jsonResponse(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...corsHeaders(),
    },
  });
}

function checkAccessToken(url, env) {
  const expected = String(env?.ACCESS_TOKEN || "").trim();
  if (!expected) return true;
  const actual = (url.searchParams.get("token") || "").trim();
  return actual === expected;
}

// ==================== Worker 入口 ====================

export default {
  async fetch(request, env, ctx) {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }
    if (request.method !== "GET" && request.method !== "HEAD") {
      return jsonResponse({ code: 0, error: "Method Not Allowed" }, 405);
    }

    const url = new URL(request.url);
    const pathname = url.pathname.replace(/\/+$/, "") || "/";

    if (pathname === "/health") {
      try {
        const { data, origin } = await edgeCall(env, "public", "GET", "/api/videos?page=1&size=1");
        return jsonResponse({
          ok: true,
          protocol: PROTOCOL,
          activeOrigin: origin,
          sampleCount: Array.isArray(data?.items) ? data.items.length : 0,
        });
      } catch (err) {
        return jsonResponse({ ok: false, error: err?.message || String(err) }, 502);
      }
    }

    if (!checkAccessToken(url, env)) {
      return jsonResponse({ code: 0, error: "Unauthorized: missing or invalid token" }, 401);
    }

    try {
      // 1. 封面解密代理
      if (pathname === "/img") {
        return await handleImageProxy(request, url, env, ctx);
      }

      // 2. 播放地址按需解析：/play/:id/:ep.m3u8 或 /play/:id/:ep-hevc.m3u8
      const playMatch = pathname.match(/^\/play\/(\d+)\/(\d+)(-hevc)?(?:\.m3u8)?$/i);
      if (playMatch) {
        return await handlePlay(url, env, playMatch[1], Number(playMatch[2]), Boolean(playMatch[3]));
      }

      // 3. 标准 Apple CMS V10 接口：/api.php/provide/vod 或带查询参数的 /
      const hasCmsParams =
        url.searchParams.has("ac") ||
        url.searchParams.has("wd") ||
        url.searchParams.has("ids") ||
        url.searchParams.has("t") ||
        url.searchParams.has("pg");

      if (pathname === "/api.php/provide/vod" || (pathname === "/" && hasCmsParams)) {
        return await handleCmsApi(url, env);
      }

      // 4. 根路径说明
      if (pathname === "/") {
        const tok = buildTokenSuffix(env, false);
        const vodEndpoint = `${url.origin}/api.php/provide/vod${tok}`;
        return jsonResponse({
          name: "HG Apple CMS V10 Bridge (Cloudflare Workers)",
          protocol: PROTOCOL,
          vodApiUrl: vodEndpoint,
          endpoints: {
            health: `${url.origin}/health`,
            list: `${url.origin}/api.php/provide/vod?ac=list&pg=1${buildTokenSuffix(env, true)}`,
            search: `${url.origin}/api.php/provide/vod?ac=videolist&wd=短剧&pg=1${buildTokenSuffix(env, true)}`,
            detail: `${url.origin}/api.php/provide/vod?ac=videolist&ids=12${buildTokenSuffix(env, true)}`,
          },
        });
      }

      return jsonResponse({ code: 0, error: "Not Found" }, 404);
    } catch (err) {
      return jsonResponse({ code: 0, error: err?.message || String(err) }, 502);
    }
  },
};
