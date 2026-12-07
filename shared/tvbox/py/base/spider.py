# -*- coding: utf-8 -*-
"""Base class TVBox Python spiders extend (`from base.spider import Spider`).

Shared by Android (Chaquopy) and iOS (embedded CPython). `requests` and `lxml` are the real packages on Android and
API-compatible shims on iOS, so this file only uses their common surface. Own code, GPL-3.0.
"""
import json
import re
import types
import sys
import urllib.parse

import _idj_host

_EMOJI = re.compile('[\U0001F600-\U0001F64F\U0001F300-\U0001F5FF\U0001F680-\U0001F6FF\U0001F1E0-\U0001F1FF]')
_TAG = re.compile('<[^>]*?>')

# 进程内依赖缓存：同一 URL 只编译一次，也避免依赖脚本互相引用时重复下载。
_DEP_CACHE = {}


def _requests_get(url):
    import requests
    return requests.get(url, timeout=10)


def _safe_module_name(name):
    """把 URL 或任意标识转成可注册进 sys.modules 的模块名。"""
    return re.sub(r'\W', '_', name)


def _load_dep_module(name, url):
    """下载并执行一个依赖脚本，返回缓存模块；失败时给出可读错误。"""
    if not re.match(r'^https?://', url):
        raise RuntimeError('依赖脚本地址必须是 http(s)：' + str(url))
    if url in _DEP_CACHE:
        return _DEP_CACHE[url]
    rsp = _requests_get(url)
    rsp.encoding = 'utf-8'
    if getattr(rsp, 'status_code', 200) >= 400:
        raise RuntimeError('依赖脚本下载失败 %s：%s' % (rsp.status_code, url))
    module_name = _safe_module_name(name)
    module = types.ModuleType(module_name)
    module.__file__ = url
    exec(compile(rsp.text, url, 'exec'), module.__dict__)
    sys.modules[module_name] = module
    sys.modules.setdefault(name, module)
    _DEP_CACHE[url] = module
    return module


def _host(name, **args):
    reply = json.loads(_idj_host.call(name, json.dumps(args, ensure_ascii=False)))
    if reply.get('e') is not None:
        raise RuntimeError(reply['e'])
    return reply.get('v')


class Spider:
    """Every content method is optional; results may be dicts (encoded by idj_runner) or JSON strings."""

    siteKey = ''

    def __init__(self):
        self.extend = ''

    # -- contract -----------------------------------------------------------------------------------------------------
    def init(self, extend=''):
        pass

    def getName(self):
        return ''

    def getDependence(self):
        return []

    def homeContent(self, filter):
        return {}

    def homeVideoContent(self):
        return {}

    def categoryContent(self, tid, pg, filter, extend):
        return {}

    def detailContent(self, ids):
        return {}

    def searchContent(self, key, quick, pg='1'):
        return {}

    def playerContent(self, flag, id, vipFlags):
        return {}

    def liveContent(self, url):
        return ''

    def localProxy(self, param):
        return None

    def isVideoFormat(self, url):
        return False

    def manualVideoCheck(self):
        return False

    def action(self, action):
        return ''

    def destroy(self):
        pass

    # -- helpers ------------------------------------------------------------------------------------------------------
    def setExtendInfo(self, extend):
        self.extend = extend

    def fetch(self, url, params=None, cookies=None, headers=None, timeout=10, verify=True, stream=False, allow_redirects=True):
        import requests
        rsp = requests.get(url, params=params, cookies=cookies, headers=headers, timeout=timeout, verify=verify, stream=stream,
                           allow_redirects=allow_redirects)
        rsp.encoding = 'utf-8'
        return rsp

    def post(self, url, params=None, data=None, json=None, cookies=None, headers=None, timeout=10, verify=True, stream=False,
             allow_redirects=True):
        import requests
        rsp = requests.post(url, params=params, data=data, json=json, cookies=cookies, headers=headers, timeout=timeout,
                            verify=verify, stream=stream, allow_redirects=allow_redirects)
        rsp.encoding = 'utf-8'
        return rsp

    def postJson(self, url, json, headers=None, cookies=None, timeout=10):
        return self.post(url, json=json, headers=headers, cookies=cookies, timeout=timeout)

    def html(self, content):
        from lxml import etree
        return etree.HTML(content)

    def xpText(self, root, expr):
        found = root.xpath(expr)
        return found[0] if found else ''

    def regStr(self, reg='', src='', group=1):
        # both historic argument orders exist: regStr(reg, src) and regStr(src=…, reg=…)
        m = re.search(reg, src)
        return m.group(group) if m else ''

    def removeHtmlTags(self, src):
        return _TAG.sub('', src)

    def cleanText(self, src):
        return _EMOJI.sub('', src)

    def str2json(self, text):
        return json.loads(text)

    def json2str(self, value):
        return json.dumps(value, ensure_ascii=False)

    def getProxyUrl(self, local=True):
        return _host('proxyUrl', local=bool(local), kind='py', siteKey=self.siteKey)

    def getCache(self, key):
        text = _host('local.get', ns=self.siteKey or 'py', k=str(key))
        if text in (None, ''):
            return None
        try:
            return json.loads(text)
        except ValueError:
            return text

    def setCache(self, key, value):
        _host('local.set', ns=self.siteKey or 'py', k=str(key), v=value if isinstance(value, str) else json.dumps(value, ensure_ascii=False))
        return 'succeed'

    def delCache(self, key):
        _host('local.delete', ns=self.siteKey or 'py', k=str(key))
        return 'succeed'

    def log(self, msg):
        _host('log', m=msg if isinstance(msg, str) else json.dumps(msg, ensure_ascii=False, default=str))

    def loadModule(self, name, fileName=None):
        """Load a dependency script: direct http(s) address, or <name>.py next to the running script (WebHTV compatible)."""
        url = fileName or name
        if re.match(r'^https?://', url):
            return _load_dep_module(name, url)
        cached = sys.modules.get(name)
        if cached is not None:
            return cached
        script_url = sys.modules.get(type(self).__module__, types.ModuleType('')).__dict__.get('__spider_url__', '')
        if not script_url:
            raise RuntimeError('无法根据站点脚本地址加载依赖：' + str(url))
        # 推导目录时去掉 query/fragment，避免带 token 的订阅地址拼错依赖 URL。
        base = urllib.parse.urlsplit(script_url)
        directory = base.path.rsplit('/', 1)[0]
        dependency_url = urllib.parse.urlunsplit((base.scheme, base.netloc, directory.rstrip('/') + '/' + url, '', ''))
        return _load_dep_module(name, dependency_url)

    def loadSpider(self, name):
        return self.loadModule(name).Spider()
