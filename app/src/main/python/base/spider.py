# -*- coding: utf-8 -*-
"""
TVBox / CatVod / FongMi 兼容的 Python Spider 抽象基类。
同时兼容经典 TVBox Python 爬虫（fetch/post/html/getProxyUrl/localProxy/getCache/setCache）
与新版 FongMi 爬虫契约（proxyUrl/proxy/link/page/action）。
"""
import json
import re
from urllib.parse import urlencode

import requests
import urllib3

try:
    from lxml import etree
except Exception:
    etree = None

urllib3.disable_warnings(urllib3.exceptions.InsecureRequestWarning)

_GLOBAL_CACHE = {}


class Spider:
    siteKey = ""
    extend = ""
    _proxy_port = 9978

    def __init__(self):
        self.extend = ""

    def init(self, extend=""):
        self.extend = extend or ""

    def getName(self):
        return self.__class__.__name__

    def isVideoFormat(self, url):
        return False

    def manualVideoCheck(self):
        return False

    def homeContent(self, filter):
        return {"class": []}

    def homeVideoContent(self):
        return {"list": []}

    def categoryContent(self, tid, pg, filter, extend):
        return {"list": []}

    def detailContent(self, ids):
        return {"list": []}

    def searchContent(self, key, quick, pg="1"):
        return {"list": []}

    def playerContent(self, flag, id, vipFlags):
        return {}

    def liveContent(self, url):
        return ""

    def localProxy(self, param):
        return [404, "text/plain", ""]

    def proxy(self, params):
        return self.localProxy(params)

    def action(self, action):
        return {}

    def destroy(self):
        pass

    def getDependence(self):
        return []

    def loadSpider(self, name):
        return None

    def loadModule(self, name):
        return None

    # ==================== 网络请求助手 ====================

    def fetch(
        self,
        url,
        params=None,
        cookies=None,
        headers=None,
        timeout=15,
        verify=False,
        stream=False,
        allow_redirects=True,
        proxies=None,
    ):
        req_headers = headers
        if req_headers is None and hasattr(self, "headers") and isinstance(self.headers, dict):
            req_headers = self.headers
        return requests.get(
            url,
            params=params,
            cookies=cookies,
            headers=req_headers,
            timeout=timeout,
            verify=verify,
            stream=stream,
            allow_redirects=allow_redirects,
            proxies=proxies,
        )

    def post(
        self,
        url,
        params=None,
        data=None,
        json=None,
        cookies=None,
        headers=None,
        timeout=15,
        verify=False,
        stream=False,
        allow_redirects=True,
        proxies=None,
    ):
        req_headers = headers
        if req_headers is None and hasattr(self, "headers") and isinstance(self.headers, dict):
            req_headers = self.headers
        return requests.post(
            url,
            params=params,
            data=data,
            json=json,
            cookies=cookies,
            headers=req_headers,
            timeout=timeout,
            verify=verify,
            stream=stream,
            allow_redirects=allow_redirects,
            proxies=proxies,
        )

    # ==================== HTML / 文本 / JSON 助手 ====================

    def html(self, text):
        if etree is None:
            raise RuntimeError("lxml is not available")
        if isinstance(text, bytes):
            return etree.HTML(text)
        return etree.HTML(text.encode("utf-8", errors="ignore"))

    def cleanText(self, src):
        if not src:
            return ""
        clean = re.sub(r"[\U0001F600-\U0001F64F\U0001F300-\U0001F5FF\U0001F680-\U0001F6FF\U0001F1E0-\U0001F1FF]", "", str(src))
        return clean.strip()

    def regStr(self, reg, src, group=1):
        if not src:
            return ""
        m = re.search(reg, str(src), re.M | re.S)
        if not m:
            return ""
        try:
            return m.group(group) or ""
        except IndexError:
            return m.group(0) or ""

    def str2json(self, text):
        return json.loads(text)

    # ==================== 本地代理 URL 助手 ====================

    def getProxyUrl(self, local=True):
        port = getattr(self, "_proxy_port", 9978) or 9978
        site_key = getattr(self, "siteKey", "") or ""
        if site_key:
            return f"http://127.0.0.1:{port}/proxy?do=py&siteKey={site_key}"
        return f"http://127.0.0.1:{port}/proxy?do=py"

    def proxyUrl(self, params=None, local=True):
        port = getattr(self, "_proxy_port", 9978) or 9978
        site_key = getattr(self, "siteKey", "") or ""
        query_map = {"do": "py"}
        if site_key:
            query_map["siteKey"] = site_key
        if isinstance(params, dict):
            for k, v in params.items():
                if k not in ("do", "siteKey") and v is not None:
                    query_map[str(k)] = str(v)
        return f"http://127.0.0.1:{port}/proxy?{urlencode(query_map)}"

    # ==================== 内存缓存与日志 ====================

    def getCache(self, key):
        return _GLOBAL_CACHE.get(f"{self.siteKey}:{key}")

    def setCache(self, key, value):
        _GLOBAL_CACHE[f"{self.siteKey}:{key}"] = value

    def delCache(self, key):
        _GLOBAL_CACHE.pop(f"{self.siteKey}:{key}", None)

    def log(self, msg):
        if isinstance(msg, (dict, list)):
            print(json.dumps(msg, ensure_ascii=False))
        else:
            print(str(msg))

    @staticmethod
    def link(name, target):
        if not isinstance(target, dict):
            return str(name)
        encoded = json.dumps(target, ensure_ascii=False, separators=(",", ":"))
        return f"[a=cr:{encoded}/]{name!s}[/a]"

    @staticmethod
    def page(items, pg, limit, total=None):
        pg = max(1, int(pg))
        limit = max(1, int(limit))
        items = list(items)
        total = len(items) if total is None else int(total)
        pagecount = max(1, (total + limit - 1) // limit)
        return {
            "page": pg,
            "pagecount": pagecount,
            "limit": limit,
            "total": total,
            "list": items,
        }
