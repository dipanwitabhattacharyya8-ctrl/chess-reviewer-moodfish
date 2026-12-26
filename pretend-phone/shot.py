import sys
from playwright.sync_api import sync_playwright
src, out, w = sys.argv[1], sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 1000
dark = 'dark' in sys.argv
with sync_playwright() as p:
    b = p.chromium.launch(executable_path='/usr/bin/google-chrome', args=['--no-sandbox']); pg = b.new_page(viewport=dict(width=w, height=900), color_scheme='dark' if dark else 'light'); pg.goto(src if '://' in src else 'file://' + src); pg.wait_for_timeout(300)
    print('height', pg.evaluate('document.documentElement.scrollHeight'), 'overflow', pg.evaluate('document.documentElement.scrollWidth > innerWidth')); pg.screenshot(path=out, full_page=True); b.close()
