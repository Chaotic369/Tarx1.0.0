# Fetch UI + research v2
- Search: Tavily first; on 401/402/403/429/432/433 it is skipped (2 min for rate limit, 6 h for credits) and the open web takes over (DuckDuckGo + lite fallback, Bing, Wikipedia, Google News).
- New PageExtract (jsoup): article body, link-density and boilerplate filter, JSON-LD, tables, steps, headings, captioned images. Also used on Tavily raw_content (first 3000 chars were mostly menus).
- WebResearch: pages start loading when the first engine answers; trust ranking (Official/Reference/News, weak sites down); figures counted across sites (x2, x3 badges); Wikipedia knowledge panel.
- Answer tab: knowledge panel, hero photo + caption, stat tiles, confirmed facts, source chips. New Photos tab (captioned grid), Visual tab (turning 3D solids, step flow, share ring, structure tree).
- Research: model numbers validated, facts-found count per place, highlights, grouped details, captioned photos, new HTML report (dark mode, score rings).
- Loading card shows the steps so far. jsoup 1.18.1 added to app/build.gradle.kts.
- Not compiled or run here.
