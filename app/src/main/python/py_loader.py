# -*- coding: utf-8 -*-
"""
Chaquopy Python 爬虫加载器与桥接入口（供 Kotlin PySpider 调用）。
"""
import hashlib
import importlib.util
import inspect
import json
import os
import sys

from base.spider import Spider as BaseSpider


def _to_json_str(value):
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    if isinstance(value, (dict, list)):
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"))
    return str(value)


def _find_spider_class(module):
    # 1. 优先找名为 Spider 且非基类本身的类
    direct = getattr(module, "Spider", None)
    if inspect.isclass(direct) and direct is not BaseSpider:
        return direct

    # 2. 找模块中定义的 BaseSpider 子类
    for _, obj in inspect.getmembers(module, inspect.isclass):
        if obj is BaseSpider:
            continue
        if obj.__module__ == module.__name__ and issubclass(obj, BaseSpider):
            return obj

    # 3. 兜底：找定义了核心爬虫方法的类
    for _, obj in inspect.getmembers(module, inspect.isclass):
        if obj.__module__ == module.__name__ and (
            hasattr(obj, "searchContent") or hasattr(obj, "homeContent") or hasattr(obj, "detailContent")
        ):
            return obj

    raise RuntimeError(f"No Spider class found in {getattr(module, '__file__', '<unknown>')}")


def load_spider(file_path, site_key="", proxy_port=9978):
    file_path = os.path.abspath(file_path)
    parent_dir = os.path.dirname(file_path)
    if parent_dir and parent_dir not in sys.path:
        sys.path.insert(0, parent_dir)

    mod_hash = hashlib.md5(file_path.encode("utf-8")).hexdigest()[:16]
    mod_name = f"tvbox_py_spider_{mod_hash}"

    spec = importlib.util.spec_from_file_location(mod_name, file_path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"Cannot load python spider spec: {file_path}")
    module = importlib.util.module_from_spec(spec)
    sys.modules[mod_name] = module
    spec.loader.exec_module(module)

    spider_cls = _find_spider_class(module)
    instance = spider_cls()
    instance.siteKey = str(site_key or "")
    instance._proxy_port = int(proxy_port or 9978)
    return instance


def call_init(spider, extend=""):
    fn = getattr(spider, "init", None)
    if not callable(fn):
        return
    try:
        sig = inspect.signature(fn)
        params = [p for p in sig.parameters.values() if p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD)]
        has_varargs = any(p.kind == p.VAR_POSITIONAL for p in sig.parameters.values())
        if len(params) >= 1 or has_varargs:
            fn(extend or "")
        else:
            fn()
    except TypeError:
        fn(extend or "")


def call_home(spider, filter_flag=True):
    fn = getattr(spider, "homeContent", None)
    if not callable(fn):
        return "{}"
    return _to_json_str(fn(bool(filter_flag)))


def call_home_video(spider):
    fn = getattr(spider, "homeVideoContent", None)
    if not callable(fn):
        return "{}"
    return _to_json_str(fn())


def call_category(spider, tid, pg, filter_flag=True, extend_json="{}"):
    fn = getattr(spider, "categoryContent", None)
    if not callable(fn):
        return "{}"
    ext = json.loads(extend_json) if extend_json else {}
    return _to_json_str(fn(str(tid), str(pg), bool(filter_flag), ext))


def call_detail(spider, ids_json="[]"):
    fn = getattr(spider, "detailContent", None)
    if not callable(fn):
        return "{}"
    ids = json.loads(ids_json) if ids_json else []
    return _to_json_str(fn(ids))


def call_search(spider, key, quick=False, pg="1"):
    fn = getattr(spider, "searchContent", None)
    if not callable(fn):
        return "{}"
    try:
        sig = inspect.signature(fn)
        params = [p for p in sig.parameters.values() if p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD)]
        has_varargs = any(p.kind == p.VAR_POSITIONAL for p in sig.parameters.values())
        if len(params) >= 3 or has_varargs:
            res = fn(str(key), bool(quick), str(pg or "1"))
        else:
            res = fn(str(key), bool(quick))
    except TypeError:
        res = fn(str(key), bool(quick))
    return _to_json_str(res)


def call_player(spider, flag, vid, vip_flags_json="[]"):
    fn = getattr(spider, "playerContent", None)
    if not callable(fn):
        return "{}"
    vip_flags = json.loads(vip_flags_json) if vip_flags_json else []
    return _to_json_str(fn(str(flag or ""), str(vid or ""), vip_flags))


def call_proxy(spider, params_json="{}"):
    params = json.loads(params_json) if params_json else {}
    # 优先调用子类重写的 localProxy 或 proxy
    fn = None
    cls = spider.__class__
    if "localProxy" in cls.__dict__:
        fn = spider.localProxy
    elif "proxy" in cls.__dict__:
        fn = spider.proxy
    else:
        fn = getattr(spider, "localProxy", None) or getattr(spider, "proxy", None)
    if not callable(fn):
        return None
    result = fn(params)
    if not isinstance(result, (list, tuple)) or len(result) < 3:
        return None
    code = int(result[0])
    mime = str(result[1] or "application/octet-stream")
    body = result[2]
    headers = result[3] if len(result) >= 4 and isinstance(result[3], dict) else {}

    # 统一将 body 转为 bytes（再打包为 Java byte[]，避免二进制数据经 UTF-8 损坏）
    if isinstance(body, str):
        body_bytes = body.encode("utf-8")
    elif isinstance(body, (bytes, bytearray, memoryview)):
        body_bytes = bytes(body)
    elif hasattr(body, "read"):
        raw = body.read()
        body_bytes = raw.encode("utf-8") if isinstance(raw, str) else bytes(raw)
    else:
        body_bytes = b""

    try:
        from java import jarray, jbyte
        java_bytes = jarray(jbyte)(body_bytes)
    except Exception:
        java_bytes = body_bytes

    headers_json = json.dumps({str(k): str(v) for k, v in headers.items()}, ensure_ascii=False)
    return [code, mime, java_bytes, headers_json]


def call_action(spider, action_str=""):
    fn = getattr(spider, "action", None)
    if not callable(fn):
        return ""
    return _to_json_str(fn(str(action_str or "")))


def call_destroy(spider):
    fn = getattr(spider, "destroy", None)
    if callable(fn):
        fn()
