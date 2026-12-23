"""Картинки 1200×630 для превью ссылок: docs/og/*.png. Запуск после build_site.py, нужен playwright и Edge."""
import json, os
from playwright.sync_api import sync_playwright

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(ROOT, "docs"); BASE = "file:///" + DOCS.replace("\\", "/") + "/"
cat = json.load(open(os.path.join(ROOT, "catalog.json"), encoding="utf-8"))
n = lambda v, l: v if isinstance(v, str) else v[l]
ico = lambda i: next(f"icons/{i}.{e}" for e in ("svg", "png") if os.path.exists(os.path.join(DOCS, "icons", f"{i}.{e}")))
CSS = """<link rel=stylesheet href="https://fonts.googleapis.com/css2?family=Golos+Text:wght@500&family=Unbounded:wght@700&display=block"><style>*{box-sizing:border-box;margin:0}
body{width:1200px;height:630px;overflow:hidden;color:#fff;font:500 32px/1.35 "Golos Text";position:relative}h1{font:700 76px/1.08 Unbounded;letter-spacing:-.02em}img{display:block}.i{border-radius:24%}</style>"""
os.makedirs(os.path.join(DOCS, "og"), exist_ok=True)
tmp = os.path.join(DOCS, "_og.html")
with sync_playwright() as p:
    b = p.chromium.launch(channel="msedge"); g = b.new_page(viewport={"width": 1200, "height": 630})
    for a in cat["apps"]:
        ru, en = n(a["name"], "ru"), n(a["name"], "en")
        if a["id"] == "depo":
            gates = "".join(f'<div style="flex:1;height:290px;border-radius:99px 99px 0 0;background:linear-gradient(#04211a,#294a2f);display:grid;place-items:center;padding-top:20px"><img class=i width=104 height=104 src="{ico(x["id"])}"></div>' for x in cat["apps"] if x["id"] != "depo")
            h = f'<body style="background:linear-gradient(#0a3b2c,#17694e);padding:64px 60px 0"><h1 style="font-size:104px">Депо · Depo</h1><p style="color:#bfe3d4;margin-top:16px">Приложения для Android и сайты · Android apps and sites</p><div style="display:flex;gap:18px;position:absolute;left:60px;right:60px;bottom:0">{gates}</div>'
        else:
            size = 76 if max(map(len, (ru, en))) < 9 else 58
            h = (f'<body style="background:linear-gradient(120deg,color-mix(in srgb,{a["color"]} 70%,#07140f),color-mix(in srgb,{a["color"]} 25%,#07140f));padding:70px 0 0 70px"><img class=i width=128 height=128 src="{ico(a["id"])}">'
                 f'<h1 style="margin-top:34px;font-size:{size}px;width:680px">{ru}{"" if ru == en else "<br>" + en}</h1><p style="margin-top:22px;width:600px;opacity:.85">{n(a["tagline"], "ru")}</p>'
                 f'<img src="shots/{a["id"]}/ru-1.webp" style="position:absolute;right:70px;top:60px;width:340px;border-radius:36px;border:8px solid #0b0f0d">')
        open(tmp, "w", encoding="utf-8").write("<!doctype html><meta charset=utf-8>" + CSS + h)
        g.goto(BASE + "_og.html"); g.evaluate("document.fonts.ready"); g.wait_for_timeout(300)
        g.screenshot(path=os.path.join(DOCS, "og", a["id"] + ".png"))
    b.close()
os.remove(tmp)
