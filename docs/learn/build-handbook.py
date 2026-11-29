#!/usr/bin/env python3
"""Build docs/learn/handbook.html — every guide in docs/learn/*.md as one page you can double-click.

Run from anywhere:  python3 docs/learn/build-handbook.py
Needs pandoc (`brew install pandoc`). The .md files stay the source of truth; never edit handbook.html.
"""
import datetime
import html
import pathlib
import re
import subprocess

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE / "handbook.html"
# Reading order; any other .md in the folder is appended after these.
ORDER = ["README", "00-start-here", "how-it-all-works", "run-the-apps", "kmp-project-guide", "02-server-side-simple", "android-compose", "ios-swiftui",
         "server-and-database", "catalog-sync-and-locks", "consent-and-offline-queues", "sync-across-devices", "derived-data-from-local-db", "koog-ai-agents", "ai-gateway", "companion-chat", "companion-memory", "privacy", "design-system", "workflow-and-tools", "BUILD-JOURNAL", "mac-setup",
         "book-notes-practical-kmp"]


def guides():
    found = {p.stem: p for p in HERE.glob("*.md")}
    names = [n for n in ORDER if n in found] + sorted(n for n in found if n not in ORDER)
    return [(n, found[n]) for n in names]


def to_html(name, path):
    body = subprocess.run(["pandoc", "-f", "gfm", "-t", "html", "--wrap=none", str(path)],
                          check=True, capture_output=True, text=True).stdout
    # Prefix ids so headings from different guides never clash; rewrite links between guides.
    body = re.sub(r'id="([^"]+)"', lambda m: f'id="{name}--{m.group(1)}"', body)
    body = re.sub(r'href="#([^"]+)"', lambda m: f'href="#{name}--{m.group(1)}"', body)
    body = re.sub(r'href="([\w.-]+)\.md#([^"]+)"', lambda m: f'href="#{m.group(1)}--{m.group(2)}"', body)
    body = re.sub(r'href="([\w.-]+)\.md"', lambda m: f'href="#{m.group(1)}"', body)
    title_match = re.search(r"<h1[^>]*>(.*?)</h1>", body, re.S)
    title = re.sub(r"<[^>]+>", "", title_match.group(1)).strip() if title_match else name
    headings = re.findall(r'<h2 id="([^"]+)"[^>]*>(.*?)</h2>', body, re.S)
    return title, body, [(hid, re.sub(r"<[^>]+>", "", text).strip()) for hid, text in headings]


def build():
    sections, nav = [], []
    for name, path in guides():
        title, body, h2s = to_html(name, path)
        sections.append(f'<section class="guide" id="{name}">{body}</section>')
        subs = "".join(f'<li><a href="#{hid}">{html.escape(text)}</a></li>' for hid, text in h2s)
        nav.append(f'<li><a class="g" href="#{name}">{html.escape(title)}</a><ol>{subs}</ol></li>')
    stamp = datetime.datetime.now().strftime("%Y-%m-%d %H:%M")
    OUT.write_text(TEMPLATE.replace("{{NAV}}", "".join(nav)).replace("{{BODY}}", "".join(sections))
                   .replace("{{STAMP}}", stamp))
    print(f"wrote {OUT.relative_to(HERE.parent.parent)} ({len(sections)} guides)")


TEMPLATE = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>YeahBuddy Handbook</title>
<link rel="preconnect" href="https://fonts.googleapis.com"><link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
<link href="https://fonts.googleapis.com/css2?family=Archivo:wdth,wght@75..100,500..800&display=swap" rel="stylesheet">
<style>
/* Colours from docs/design/tokens.json (dark = brand; light follows the system) */
:root{--bg:#0D1726;--surface:#14213A;--raised:#1C2C47;--line:#2C3F5E;--text:#EEF2F7;--text2:#AEBBCC;--text3:#8495AD;--accent:#FF9A47;--link:#6CBBF2;--code:#0A1220}
@media (prefers-color-scheme: light){:root{--bg:#F3F6FA;--surface:#FFFFFF;--raised:#E8EEF5;--line:#C9D4E1;--text:#0D1726;--text2:#44546B;--text3:#5C6B80;--accent:#A64B00;--link:#1A69AA;--code:#EEF2F7}}
*{box-sizing:border-box}html{scroll-behavior:smooth;scroll-padding-top:16px}
body{margin:0;background:var(--bg);color:var(--text);font:16px/1.6 -apple-system,BlinkMacSystemFont,"SF Pro Text",Roboto,system-ui,sans-serif}
::selection{background:var(--accent);color:#0D1726}
nav{position:fixed;inset:0 auto 0 0;width:300px;overflow:auto;background:var(--surface);border-right:1px solid var(--line);padding:24px 16px 48px}
nav .brand{font:800 22px/1 Archivo,sans-serif;font-stretch:80%;margin:0 8px 4px}nav .stamp{color:var(--text3);font-size:12px;margin:0 8px 16px}
nav input{width:100%;padding:10px 12px;border-radius:8px;border:1px solid var(--line);background:var(--bg);color:var(--text);font:inherit;margin-bottom:12px}
nav ol{list-style:none;margin:0;padding:0}nav li{margin:2px 0}
nav a{display:block;padding:6px 8px;border-radius:8px;color:var(--text2);text-decoration:none;font-size:14px}
nav a:hover,nav a.on{background:var(--raised);color:var(--text)}nav a.g{color:var(--text);font-weight:600;font-size:15px}
nav ol ol{margin:0 0 8px 10px;border-left:1px solid var(--line);padding-left:6px}nav ol ol a{font-size:13px;padding:4px 8px}
main{margin-left:300px;padding:40px 48px 120px;max-width:980px}
.guide{border-bottom:1px solid var(--line);padding-bottom:48px;margin-bottom:56px}
h1,h2,h3{font-family:Archivo,sans-serif;line-height:1.2;letter-spacing:-.01em}
h1{font-size:40px;font-stretch:80%;font-weight:800;margin:0 0 16px}h2{font-size:26px;margin:48px 0 12px}h3{font-size:19px;margin:32px 0 8px}
p,li{color:var(--text)}a{color:var(--link)}strong{color:var(--text)}hr{border:0;border-top:1px solid var(--line);margin:32px 0}
code{font:14px/1.5 ui-monospace,SFMono-Regular,Menlo,monospace;background:var(--raised);padding:1px 6px;border-radius:4px}
pre{background:var(--code);border:1px solid var(--line);border-radius:12px;padding:16px;overflow:auto}pre code{background:none;padding:0;font-size:13.5px}
table{border-collapse:collapse;width:100%;margin:16px 0;font-size:14.5px;display:block;overflow:auto}
th,td{border-bottom:1px solid var(--line);padding:8px 10px;text-align:left;vertical-align:top}th{color:var(--text2);font-weight:600;background:var(--surface)}
blockquote{margin:16px 0;padding:8px 16px;border-left:1px solid var(--accent);color:var(--text2);background:var(--surface);border-radius:0 8px 8px 0}
.hide{display:none}
@media (max-width:900px){nav{position:static;width:auto;border-right:0;border-bottom:1px solid var(--line)}main{margin:0;padding:24px 16px 80px}h1{font-size:32px}}
</style></head><body>
<nav aria-label="Guides"><div class="brand">YeahBuddy Handbook</div><div class="stamp">Built {{STAMP}} from docs/learn/*.md</div>
<input type="search" placeholder="Filter sections…" aria-label="Filter sections"><ol>{{NAV}}</ol></nav>
<main>{{BODY}}</main>
<script>
// Filter the sidebar, and highlight the section you're reading.
const input=document.querySelector('nav input'),items=[...document.querySelectorAll('nav ol ol li')];
input.addEventListener('input',()=>{const q=input.value.toLowerCase();items.forEach(li=>li.classList.toggle('hide',q&&!li.textContent.toLowerCase().includes(q)))});
const links=new Map([...document.querySelectorAll('nav a')].map(a=>[a.getAttribute('href').slice(1),a]));
const io=new IntersectionObserver(entries=>entries.forEach(e=>{
  if(!e.isIntersecting)return;
  links.forEach(a=>a.classList.remove('on'));
  links.get(e.target.id)?.classList.add('on');
}),{rootMargin:'0px 0px -80% 0px'});
document.querySelectorAll('section.guide,h2[id]').forEach(el=>{if(links.has(el.id))io.observe(el)});
</script></body></html>
"""

if __name__ == "__main__":
    build()
