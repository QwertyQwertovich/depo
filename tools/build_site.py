"""Собирает сайт docs/ из catalog.json: главная, страница на каждое приложение, иконки и картинки для превью ссылок.

Запуск из корня репозитория: python tools/build_site.py
Версии на страницах обновляются в браузере по GitHub API; в HTML вшиты те, что были при сборке (нужен gh).
"""
import html, io, json, os, re, subprocess, sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(ROOT, "docs")
RES = os.path.join(ROOT, "store", "app", "src", "main", "res")
SITE = "https://qwertyqwertovich.github.io/depo"
A = "{http://schemas.android.com/apk/res/android}"
cat = json.load(open(os.path.join(ROOT, "catalog.json"), encoding="utf-8"))


def t(v, lang):
    return v if isinstance(v, str) else v[lang]


def both(v, tag="span"):
    """Обе версии текста сразу; лишнюю прячет CSS по html[lang]."""
    if isinstance(v, str):
        return html.escape(v)
    return "".join(f'<{tag} class="{l}" lang="{l}">{html.escape(v[l])}</{tag}>' for l in ("ru", "en"))


def color(c):
    """#AARRGGBB Android -> цвет и непрозрачность SVG."""
    return ("#" + c[3:], int(c[1:3], 16) / 255) if len(c) == 9 else (c, 1)


def svg_layer(path, defs, pre):
    root = ET.parse(path).getroot()
    if root.tag == "shape":
        g = root.find("gradient"); s = root.find("solid")
        if s is not None:
            return f'<path d="M0 0h108v108H0z" fill="{color(s.get(A + "color"))[0]}"/>'
        defs.append(f'<linearGradient id="{pre}g" x1="0" y1="0" x2="0" y2="1"><stop stop-color="{g.get(A + "startColor")}"/><stop offset="1" stop-color="{g.get(A + "endColor")}"/></linearGradient>')
        return f'<path d="M0 0h108v108H0z" fill="url(#{pre}g)"/>'
    k = 108 / float(root.get(A + "viewportWidth"))

    def walk(n):
        out = ""
        for e in n:
            f = lambda a, d=None: e.get(A + a, d)
            if e.tag == "group":
                out += f'<g transform="translate({f("translateX", "0")} {f("translateY", "0")}) scale({f("scaleX", "1")} {f("scaleY", "1")})">{walk(e)}</g>'
            elif e.tag == "path":
                at = ""
                grad = e.find(".//gradient")
                if grad is not None:
                    i = f"{pre}{len(defs)}"; h = lambda a: grad.get(A + a)
                    stops = [(0, h("startColor")), (0.5, h("centerColor")), (1, h("endColor"))]
                    st = "".join(f'<stop offset="{o}" stop-color="{color(c)[0]}" stop-opacity="{color(c)[1]:.2f}"/>' for o, c in stops if c)
                    if h("type") == "radial":
                        defs.append(f'<radialGradient id="{i}" gradientUnits="userSpaceOnUse" cx="{h("centerX")}" cy="{h("centerY")}" r="{h("gradientRadius")}">{st}</radialGradient>')
                    else:
                        defs.append(f'<linearGradient id="{i}" gradientUnits="userSpaceOnUse" x1="{h("startX")}" y1="{h("startY")}" x2="{h("endX")}" y2="{h("endY")}">{st}</linearGradient>')
                    at += f' fill="url(#{i})"'
                elif f("fillColor"):
                    c, o = color(f("fillColor")); at += f' fill="{c}" fill-opacity="{o * float(f("fillAlpha", "1")):.2f}"'
                else:
                    at += ' fill="none"'
                if f("strokeColor"):
                    c, o = color(f("strokeColor")); at += f' stroke="{c}" stroke-opacity="{o * float(f("strokeAlpha", "1")):.2f}" stroke-width="{f("strokeWidth", "1")}" stroke-linecap="{f("strokeLineCap", "butt")}"'
                out += f'<path d="{f("pathData")}"{at}/>'
        return out
    return f'<g transform="scale({k})">{walk(root)}</g>'


def icon(i):
    """Имя файла иконки в docs/icons; собирается из тех же ресурсов, что и в приложении."""
    d = os.path.join(RES, "drawable")
    if os.path.exists(os.path.join(d, f"app_{i}_fg.xml")):
        defs = []
        body = svg_layer(os.path.join(d, f"app_{i}_bg.xml"), defs, "b") + svg_layer(os.path.join(d, f"app_{i}_fg.xml"), defs, "f")
        open(os.path.join(DOCS, "icons", i + ".svg"), "w", encoding="utf-8").write(
            f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72"><defs>{"".join(defs)}</defs>{body}</svg>')
        return i + ".svg"
    data = open(os.path.join(RES, "drawable-nodpi", f"app_{i}.png"), "rb").read()
    open(os.path.join(DOCS, "icons", i + ".png"), "wb").write(data)
    return i + ".png"


def releases(repo):
    r = subprocess.run(["gh", "api", f"repos/{repo}/releases?per_page=100"], capture_output=True, encoding="utf-8")
    return json.loads(r.stdout) if r.returncode == 0 else []


def latest(a, cache={}):
    rel = cache.setdefault(a["repo"], None) or releases(a["repo"]); cache[a["repo"]] = rel
    p = a.get("tagPrefix", "")
    best = None
    for r in rel:
        if r["draft"] or r["prerelease"] or not r["tag_name"].startswith(p):
            continue
        f = next((x for x in r["assets"] if x["name"] == a["asset"]), None)
        v = [int(x) for x in re.findall(r"\d+", r["tag_name"][len(p):])]
        if f and (best is None or v > best[0]):
            best = (v, r["tag_name"][len(p):].lstrip("v"), f["browser_download_url"], f["size"], r["published_at"][:10])
    return best and dict(zip(("version", "url", "size", "date"), best[1:]))


ANDROID = {21: "5", 26: "8", 29: "10", 31: "12"}
HEAD = open(os.path.join(ROOT, "tools", "head.html"), encoding="utf-8").read()


def page(path, title, desc, image, body, up):
    os.makedirs(os.path.dirname(os.path.join(DOCS, path)) or DOCS, exist_ok=True)
    url = f"{SITE}/{path.replace('index.html', '')}"
    out = HEAD
    for k, v in dict(TITLE=title, DESC=desc, IMAGE=f"{SITE}/{image}", URL=url).items():
        out = out.replace("{{" + k + "}}", html.escape(v, quote=True))
    out = out.replace("{{UP}}", up).replace("{{BODY}}", body)
    open(os.path.join(DOCS, path), "w", encoding="utf-8", newline="\n").write(out)


def share_btn(url, label=True):
    text = both({"ru": "Поделиться", "en": "Share"}) if label else ""
    return f'<button class="btn quiet share" data-url="{url}" aria-label="Share"><svg viewBox="0 0 24 24"><path d="M12 15V3m0 0L8 7m4-4 4 4M5 12v8h14v-8"/></svg>{text}</button>'


def main():
    os.makedirs(os.path.join(DOCS, "icons"), exist_ok=True)
    apps = cat["apps"]; icons = {x["id"]: icon(x["id"]) for x in apps + cat["sites"]}
    rel = {a["id"]: latest(a) for a in apps}
    store = next(a for a in apps if a["id"] == "depo"); rest = [a for a in apps if a is not store]
    data = {a["id"]: {"repo": a["repo"], "prefix": a.get("tagPrefix", ""), "asset": a["asset"]} for a in apps}
    script = f"<script>window.APPS={json.dumps(data, separators=(',', ':'))}</script>"

    def dl(a):
        r = rel[a["id"]]; href = r["url"] if r else f'https://github.com/{a["repo"]}/releases'
        mb = f'{r["size"] / 1048576:.1f}' if r else ""
        return (f'<a class="btn main" data-app="{a["id"]}" href="{href}">' + both({"ru": "Скачать APK", "en": "Download APK"}) +
                f'<small><b class="ver">{r["version"] if r else ""}</b> · <b class="mb">{mb}</b> ' + both({"ru": "МБ", "en": "MB"}) + "</small></a>").replace("<small>", "<small>" if r else "<small hidden>")

    gates = "".join(
        f'<a class="gate" href="{a["id"]}/"><span class="arch"><i></i><img src="icons/{icons[a["id"]]}" alt="" width="84" height="84"></span>'
        f'<svg class="rails" viewBox="0 0 100 60" preserveAspectRatio="none"><path class="sl" d="M30 8H70M27 24H73M23 40H77M19 56H81"/><path d="M38 0 26 60M62 0 74 60"/></svg><b>{both(a["name"])}</b></a>' for a in rest)
    cards = ""
    for a in rest:
        shots = "".join(f'<img class="{l}" src="shots/{a["id"]}/{l}-1.webp" alt="" loading="lazy" width="540" height="1152">' for l in ("ru", "en")) if a["shots"] else ""
        cards += (f'<a class="card" style="--c:{a["color"]}" href="{a["id"]}/"><div class="txt"><img class="ico" src="icons/{icons[a["id"]]}" alt="" width="64" height="64">'
                  f'<h3>{both(a["name"])}</h3><p>{both(a["tagline"])}</p></div><div class="peek">{shots}</div></a>')
    sites = "".join(
        f'<li><a href="{s["url"]}"><img class="ico" src="icons/{icons[s["id"]]}" alt="" width="64" height="64"><span><b>{both(s["name"])}</b><em>{both(s["tagline"])}</em></span></a>{share_btn(s["url"], False)}</li>' for s in cat["sites"])
    page("index.html", "Депо · Depo", "Приложения и сайты QwertyQwertovich для Android · Android apps and sites by QwertyQwertovich", "og/depo.png", f'''
<section class="depot"><div class="wrap">
<h1>{both({"ru": "Депо", "en": "Depo"})}</h1>
<p class="lead">{both({"ru": "Мои приложения для Android и сайты. Выбирайте ворота или поставьте магазин: он сам найдёт новые версии.", "en": "My Android apps and sites. Pick a gate, or get the store: it finds new versions by itself."})}</p>
<div class="acts">{dl(store)}{share_btn(SITE + "/")}</div>
<nav class="gates">{gates}</nav></div></section>
<main class="wrap"><h2>{both({"ru": "Приложения", "en": "Apps"})}</h2><div class="cards">{cards}</div>
<h2>{both({"ru": "Сайты", "en": "Sites"})}</h2><ul class="sites">{sites}</ul></main>{script}''', "")

    for a in apps:
        i = a["id"]; r = rel[i]; about = {}
        for l in ("ru", "en"):
            parts = a["about"][l].split("\n\n"); s = ""
            for p in parts:
                lines = p.split("\n")
                s += "<ul>" + "".join(f"<li>{html.escape(x[2:])}</li>" for x in lines) + "</ul>" if lines[0].startswith("• ") else f"<p>{html.escape(p)}</p>"
            about[l] = s
        shots = "".join(f'<button class="shot {l}"><img src="../shots/{i}/{l}-{n}.webp" alt="Screenshot {n}" width="540" height="1152"{" loading=lazy" if n > 2 else ""}></button>' for l in ("ru", "en") for n in range(1, a["shots"] + 1))
        src = f'https://github.com/{a["repo"]}' + (f'/tree/main/{a["source"]}' if a["source"] else "")
        # у приложения в общем репозитории без папки исходников показывать нечего
        source = "" if a["repo"] == store["repo"] and not a["source"] else f'<div><dt>{both({"ru": "Исходники", "en": "Source"})}</dt><dd><a href="{src}">GitHub</a></dd></div>'
        intent = f"intent://qwertyqwertovich.github.io/depo/{i}/#Intent;scheme=https;package=de.depo;S.browser_fallback_url={SITE.replace(':', '%3A').replace('/', '%2F')}%2Fdepo%2F;end"
        opn = "" if a is store else f'<a class="btn quiet android" href="{intent}">{both({"ru": "Открыть в «Депо»", "en": "Open in Depo"})}</a>'
        page(f"{i}/index.html", f'{t(a["name"], "ru")} · {t(a["name"], "en")}' if t(a["name"], "ru") != t(a["name"], "en") else t(a["name"], "ru"),
             f'{t(a["tagline"], "ru")} · {t(a["tagline"], "en")}', f"og/{i}.png", f'''
<article style="--c:{a["color"]}"><header class="app"><div class="wrap"><img class="ico" src="../icons/{icons[i]}" alt="" width="128" height="128">
<div><h1>{both(a["name"])}</h1><p class="lead">{both(a["tagline"])}</p></div>
<div class="acts">{dl(a)}{opn}{share_btn(f"{SITE}/{i}/")}</div></div></header>
<div class="strip">{shots}</div>
<main class="wrap about">{"".join(f'<div class="{l}" lang="{l}">{about[l]}</div>' for l in ("ru", "en"))}
<dl><div><dt>{both({"ru": "Версия", "en": "Version"})}</dt><dd class="ver" data-app="{i}">{r["version"] if r else "—"}</dd></div>
<div><dt>{both({"ru": "Обновлено", "en": "Updated"})}</dt><dd class="date" data-app="{i}">{r["date"] if r else "—"}</dd></div>
<div><dt>Android</dt><dd>{ANDROID[a["minSdk"]]}+</dd></div>
{source}</dl>
</main></article><dialog id="zoom"><img alt=""></dialog>{script}''', "../")
    print("готово:", ", ".join(f'{k} {v["version"] if v else "нет релиза"}' for k, v in rel.items()))


if __name__ == "__main__":
    sys.stdout = io.TextIOWrapper(sys.stdout.buffer, encoding="utf-8")
    main()
