package com.prism.browser

internal object StartPage {
    const val BASE_URL = "https://prism.local/"

    fun html(): String = """
        <!doctype html>
        <html lang="en">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
        <meta name="theme-color" content="#0A0B14">
        <title>Prism</title>
        <link rel="preconnect" href="https://fonts.googleapis.com">
        <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>
        <link href="https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600;700&family=Space+Grotesk:wght@500;600;700&display=swap" rel="stylesheet">
        <style>
        *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
        html,body{margin:0;min-height:100%;font-family:'DM Sans',system-ui,-apple-system,sans-serif;color:#fff;background:#0a0b14;overflow-x:hidden}
        body{min-height:100vh;background-size:cover;background-position:center;background-attachment:fixed;position:relative;transition:background .5s ease}

        /* Animated liquid-aurora mesh backdrop (works 100% offline!) */
        .aurora{position:fixed;inset:0;z-index:0;pointer-events:none;transition:opacity .5s ease;overflow:hidden;
          background:
            radial-gradient(circle at 18% 18%, rgba(139,92,246,.42), transparent 46%),
            radial-gradient(circle at 84% 24%, rgba(56,189,248,.30), transparent 44%),
            radial-gradient(circle at 72% 80%, rgba(232,121,249,.24), transparent 46%),
            radial-gradient(circle at 22% 84%, rgba(45,212,191,.18), transparent 42%),
            #0a0b14;
        }
        .orb{position:absolute;border-radius:50%;filter:blur(64px);opacity:.55;animation:drift 16s ease-in-out infinite alternate}
        .orb.a{width:320px;height:320px;top:-60px;left:-80px;background:#7c3aed}
        .orb.b{width:280px;height:280px;top:16%;right:-90px;background:#0ea5e9;animation-delay:-5s;animation-duration:20s}
        .orb.c{width:300px;height:300px;bottom:-80px;left:22%;background:#d946ef;animation-delay:-9s;animation-duration:22s}
        @keyframes drift{
          0%{transform:translate3d(0,0,0) scale(1)}
          100%{transform:translate3d(34px,28px,0) scale(1.12)}
        }

        .scrim{position:fixed;inset:0;z-index:0;pointer-events:none;
          background:linear-gradient(180deg,rgba(8,9,18,.28),rgba(8,9,18,.52) 48%,rgba(8,9,18,.84))}

        .page{position:relative;z-index:1;max-width:680px;margin:0 auto;padding:6vh 22px 130px}

        @keyframes rise{from{opacity:0;transform:translateY(18px) scale(.96)}to{opacity:1;transform:none}}

        /* Top glass status row */
        .topline{display:flex;align-items:center;justify-content:space-between;margin-bottom:26px;animation:rise .6s cubic-bezier(.22,1,.36,1) both}
        .badge{display:inline-flex;align-items:center;gap:8px;padding:7px 14px;border-radius:999px;
          font-size:11px;font-weight:600;letter-spacing:.7px;text-transform:uppercase;color:#ffffffdc;
          background:linear-gradient(180deg,rgba(255,255,255,.16),rgba(255,255,255,.05));
          border:1px solid rgba(255,255,255,.22);
          backdrop-filter:blur(22px) saturate(1.8);-webkit-backdrop-filter:blur(22px) saturate(1.8);
          box-shadow:inset 0 1px 0 rgba(255,255,255,.45)}
        .dot{width:7px;height:7px;border-radius:50%;background:linear-gradient(135deg,#c4b5fd,#7dd3fc);box-shadow:0 0 10px #a78bfa}
        .date{font-size:12px;color:#ffffffb8;letter-spacing:.5px;font-weight:500}

        /* Hero clock + greeting */
        .hero{margin-bottom:22px;animation:rise .7s cubic-bezier(.22,1,.36,1) .04s both}
        .clock{font:600 clamp(44px,13vw,64px)/1 'Space Grotesk',system-ui,sans-serif;letter-spacing:-2.4px;
          background:linear-gradient(180deg,#ffffff 0%,#e0d9ff 58%,#bae6fd 100%);
          -webkit-background-clip:text;background-clip:text;color:transparent}
        .greeting{font:600 clamp(22px,6vw,30px)/1.15 'Space Grotesk',system-ui,sans-serif;letter-spacing:-.8px;margin:8px 0 4px}
        .sub{margin:0;color:#ffffffad;font-size:14px}

        /* Liquid-glass search capsule */
        .search-wrap{animation:rise .72s cubic-bezier(.22,1,.36,1) .08s both}
        .search{display:flex;align-items:center;gap:12px;padding:0 18px;height:58px;border-radius:29px;
          border:1px solid rgba(255,255,255,.32);
          background:linear-gradient(180deg,rgba(255,255,255,.22),rgba(255,255,255,.07));
          backdrop-filter:blur(28px) saturate(1.9);-webkit-backdrop-filter:blur(28px) saturate(1.9);
          box-shadow:inset 0 1px 0 rgba(255,255,255,.55),inset 0 -1px 0 rgba(125,211,252,.18),0 18px 42px rgba(0,0,0,.32);
          transition:transform .38s cubic-bezier(.34,1.56,.64,1),border-color .25s}
        .search:focus-within{transform:scale(1.02);border-color:rgba(196,181,253,.72)}
        .search svg{width:19px;height:19px;opacity:.85;flex:none}
        .search input{width:100%;border:0;outline:0;background:transparent;color:#fff;font:500 15px 'DM Sans',system-ui,sans-serif}
        .search input::placeholder{color:#ffffffa8}

        /* Search engine switcher pills */
        .engines{display:flex;gap:8px;overflow-x:auto;padding:12px 2px 2px;scrollbar-width:none}
        .engines::-webkit-scrollbar{display:none}
        .eng{flex:none;border:1px solid rgba(255,255,255,.16);background:rgba(255,255,255,.07);color:#ffffffc8;
          padding:6px 13px;border-radius:999px;font:600 11.5px 'DM Sans',sans-serif;cursor:pointer;
          backdrop-filter:blur(16px);-webkit-backdrop-filter:blur(16px);
          transition:transform .28s cubic-bezier(.34,1.56,.64,1),background .2s,color .2s,border-color .2s}
        .eng:active{transform:scale(.92)}
        .eng.active{background:linear-gradient(135deg,rgba(196,181,253,.36),rgba(125,211,252,.28));
          border-color:rgba(255,255,255,.46);color:#fff;box-shadow:inset 0 1px 0 rgba(255,255,255,.42)}

        /* Section headers */
        .section{display:flex;align-items:center;justify-content:space-between;margin:28px 2px 12px}
        .section strong{font:600 13.5px 'Space Grotesk',system-ui,sans-serif;letter-spacing:.25px}
        .section span{font-size:10.5px;color:#ffffff90;letter-spacing:.7px;font-weight:600}

        /* Quick-access liquid-glass tiles */
        .sites{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:10px}
        .site{min-height:92px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:9px;
          text-decoration:none;color:#fff;border-radius:26px;position:relative;overflow:hidden;
          border:1px solid rgba(255,255,255,.22);
          background:linear-gradient(180deg,rgba(255,255,255,.17),rgba(255,255,255,.05));
          backdrop-filter:blur(22px) saturate(1.8);-webkit-backdrop-filter:blur(22px) saturate(1.8);
          box-shadow:inset 0 1px 0 rgba(255,255,255,.42),inset 0 -1px 0 rgba(255,255,255,.08),0 10px 26px rgba(0,0,0,.22);
          animation:rise .68s cubic-bezier(.22,1,.36,1) both;
          transition:transform .38s cubic-bezier(.34,1.56,.64,1),background .2s}
        .site:active{transform:scale(.90);background:rgba(255,255,255,.24)}
        .site:nth-child(2){animation-delay:.03s}.site:nth-child(3){animation-delay:.06s}.site:nth-child(4){animation-delay:.09s}
        .site:nth-child(5){animation-delay:.12s}.site:nth-child(6){animation-delay:.15s}.site:nth-child(7){animation-delay:.18s}.site:nth-child(8){animation-delay:.21s}
        .ico{width:34px;height:34px;border-radius:12px;display:flex;align-items:center;justify-content:center;
          font:700 14px 'Space Grotesk',sans-serif;color:#fff;position:relative;overflow:hidden;
          background:var(--c,rgba(255,255,255,.18));box-shadow:0 6px 16px rgba(0,0,0,.22)}
        .ico img{position:absolute;inset:0;width:100%;height:100%;object-fit:contain;background:#fff;padding:4px;border-radius:12px}
        .site .lbl{font-size:11px;font-weight:600;color:#ffffffec}

        /* Atmospheres / Wallpapers */
        .wallpapers{display:flex;gap:10px;overflow-x:auto;padding:2px 2px 10px;scrollbar-width:none}
        .wallpapers::-webkit-scrollbar{display:none}
        .wall{flex:none;width:94px;height:62px;border:1.8px solid rgba(255,255,255,.28);border-radius:20px;
          background-size:cover;background-position:center;position:relative;overflow:hidden;cursor:pointer;padding:0;
          transition:transform .38s cubic-bezier(.34,1.56,.64,1),border-color .22s,box-shadow .22s}
        .wall:active{transform:scale(.92)}
        .wall.active{border-color:#e9d5ff;box-shadow:0 0 0 2px rgba(196,181,253,.45),0 8px 20px rgba(0,0,0,.35)}
        .wall:after{content:attr(data-name);position:absolute;inset:auto 0 0;padding:14px 5px 6px;text-align:center;
          font:600 10px 'DM Sans',sans-serif;color:#fff;background:linear-gradient(transparent,rgba(0,0,0,.72))}

        .foot{margin-top:26px;text-align:center;color:#ffffff66;font-size:10.5px;letter-spacing:.9px;font-weight:600}
        @media(min-width:600px){.page{padding-top:9vh}.sites{gap:13px}.site{min-height:104px}.site .lbl{font-size:12px}}
        </style>
        </head>
        <body>
        <div class="aurora" id="aurora">
          <div class="orb a"></div>
          <div class="orb b"></div>
          <div class="orb c"></div>
        </div>
        <div class="scrim"></div>

        <main class="page">
          <div class="topline">
            <div class="badge"><span class="dot"></span><span>Prism</span></div>
            <div class="date" id="date">TODAY</div>
          </div>

          <section class="hero">
            <div class="clock" id="clock">--:--</div>
            <h1 class="greeting" id="greet">Welcome back.</h1>
            <p class="sub">Liquid glass browsing, tuned for focus.</p>
          </section>

          <section class="search-wrap">
            <form class="search" id="searchForm" action="https://www.google.com/search" method="get">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round">
                <circle cx="11" cy="11" r="7.2"/><path d="m16.5 16.5 4 4"/>
              </svg>
              <input id="searchInput" name="q" autocomplete="off" placeholder="Search with Google..." aria-label="Search the web">
            </form>
            <div class="engines" id="engines">
              <button type="button" class="eng active" data-name="Google" data-action="https://www.google.com/search" data-param="q">Google</button>
              <button type="button" class="eng" data-name="DuckDuckGo" data-action="https://duckduckgo.com/" data-param="q">DuckDuckGo</button>
              <button type="button" class="eng" data-name="YouTube" data-action="https://www.youtube.com/results" data-param="search_query">YouTube</button>
              <button type="button" class="eng" data-name="GitHub" data-action="https://github.com/search" data-param="q">GitHub</button>
              <button type="button" class="eng" data-name="Wikipedia" data-action="https://en.wikipedia.org/w/index.php" data-param="search">Wikipedia</button>
            </div>
          </section>

          <div class="section"><strong>Quick access</strong><span>PINNED SITES</span></div>
          <div class="sites">
            <a class="site" href="https://www.google.com"><span class="ico" style="--c:linear-gradient(135deg,#4f46e5,#0ea5e9)">G<img src="https://www.google.com/s2/favicons?domain=google.com&sz=64" onerror="this.remove()"></span><span class="lbl">Google</span></a>
            <a class="site" href="https://www.youtube.com"><span class="ico" style="--c:linear-gradient(135deg,#e11d48,#f97316)">Y<img src="https://www.google.com/s2/favicons?domain=youtube.com&sz=64" onerror="this.remove()"></span><span class="lbl">YouTube</span></a>
            <a class="site" href="https://github.com"><span class="ico" style="--c:linear-gradient(135deg,#334155,#6366f1)">G<img src="https://www.google.com/s2/favicons?domain=github.com&sz=64" onerror="this.remove()"></span><span class="lbl">GitHub</span></a>
            <a class="site" href="https://www.wikipedia.org"><span class="ico" style="--c:linear-gradient(135deg,#475569,#94a3b8)">W<img src="https://www.google.com/s2/favicons?domain=wikipedia.org&sz=64" onerror="this.remove()"></span><span class="lbl">Wikipedia</span></a>
            <a class="site" href="https://www.reddit.com"><span class="ico" style="--c:linear-gradient(135deg,#ea580c,#f43f5e)">R<img src="https://www.google.com/s2/favicons?domain=reddit.com&sz=64" onerror="this.remove()"></span><span class="lbl">Reddit</span></a>
            <a class="site" href="https://www.instagram.com"><span class="ico" style="--c:linear-gradient(135deg,#d946ef,#f97316)">I<img src="https://www.google.com/s2/favicons?domain=instagram.com&sz=64" onerror="this.remove()"></span><span class="lbl">Instagram</span></a>
            <a class="site" href="https://chatgpt.com"><span class="ico" style="--c:linear-gradient(135deg,#0d9488,#38bdf8)">C<img src="https://www.google.com/s2/favicons?domain=chatgpt.com&sz=64" onerror="this.remove()"></span><span class="lbl">ChatGPT</span></a>
            <a class="site" href="https://x.com"><span class="ico" style="--c:linear-gradient(135deg,#1e293b,#64748b)">X<img src="https://www.google.com/s2/favicons?domain=x.com&sz=64" onerror="this.remove()"></span><span class="lbl">X</span></a>
          </div>

          <div class="section"><strong>Atmospheres</strong><span>TAP TO SHIFT</span></div>
          <div class="wallpapers" id="wallpapers">
            <button type="button" class="wall active" data-name="Aurora" data-mode="css" data-mesh="aurora" style="background:radial-gradient(circle at 25% 25%,#8b5cf6,transparent 60%),radial-gradient(circle at 80% 35%,#38bdf8,transparent 58%),radial-gradient(circle at 60% 85%,#e879f9,transparent 55%),#0a0b14"></button>
            <button type="button" class="wall" data-name="Ocean" data-mode="css" data-mesh="ocean" style="background:radial-gradient(circle at 20% 25%,#0ea5e9,transparent 60%),radial-gradient(circle at 80% 75%,#2dd4bf,transparent 55%),#06111e"></button>
            <button type="button" class="wall" data-name="Sunset" data-mode="css" data-mesh="sunset" style="background:radial-gradient(circle at 25% 20%,#f43f5e,transparent 58%),radial-gradient(circle at 80% 60%,#fb923c,transparent 56%),#180a16"></button>
            <button type="button" class="wall" data-name="Alpine" data-mode="img" data-bg="https://images.unsplash.com/photo-1470770841072-f978cf4d019e?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1470770841072-f978cf4d019e?auto=format&fit=crop&w=240&q=65')"></button>
            <button type="button" class="wall" data-name="Golden" data-mode="img" data-bg="https://images.unsplash.com/photo-1470252649378-9c29740c9fa8?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1470252649378-9c29740c9fa8?auto=format&fit=crop&w=240&q=65')"></button>
            <button type="button" class="wall" data-name="Night" data-mode="img" data-bg="https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1400&q=85" style="background-image:url('https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=240&q=65')"></button>
          </div>

          <div class="foot">PRISM · LIQUID GLASS</div>
        </main>

        <script>
        const aurora = document.getElementById('aurora');
        const meshes = {
          aurora: ['#7c3aed', '#0ea5e9', '#d946ef', 'radial-gradient(circle at 18% 18%, rgba(139,92,246,.42), transparent 46%),radial-gradient(circle at 84% 24%, rgba(56,189,248,.30), transparent 44%),radial-gradient(circle at 72% 80%, rgba(232,121,249,.24), transparent 46%),#0a0b14'],
          ocean: ['#0284c7', '#14b8a6', '#6366f1', 'radial-gradient(circle at 18% 24%, rgba(14,165,233,.40), transparent 48%),radial-gradient(circle at 82% 72%, rgba(45,212,191,.32), transparent 46%),#06111e'],
          sunset: ['#e11d48', '#f97316', '#a855f7', 'radial-gradient(circle at 20% 22%, rgba(244,63,94,.38), transparent 48%),radial-gradient(circle at 84% 66%, rgba(251,146,60,.30), transparent 48%),#180a16']
        };
        const orbs = [...aurora.querySelectorAll('.orb')];
        const walls = [...document.querySelectorAll('.wall')];
        function applyWall(btn) {
          walls.forEach(w => w.classList.toggle('active', w === btn));
          if (btn.dataset.mode === 'css') {
            const m = meshes[btn.dataset.mesh] || meshes.aurora;
            document.body.style.backgroundImage = 'none';
            aurora.style.opacity = '1';
            aurora.style.background = m[3];
            orbs[0].style.background = m[0];
            orbs[1].style.background = m[1];
            orbs[2].style.background = m[2];
          } else {
            aurora.style.opacity = '0';
            document.body.style.backgroundImage = 'url("' + btn.dataset.bg + '")';
          }
          try { localStorage.setItem('prism-atmosphere', btn.dataset.name); } catch (e) {}
        }
        walls.forEach(w => w.addEventListener('click', () => applyWall(w)));
        try {
          const saved = localStorage.getItem('prism-atmosphere');
          applyWall(walls.find(w => w.dataset.name === saved) || walls[0]);
        } catch (e) { applyWall(walls[0]); }

        // Search engine switcher
        const form = document.getElementById('searchForm');
        const input = document.getElementById('searchInput');
        const engs = [...document.querySelectorAll('.eng')];
        function setEngine(btn) {
          engs.forEach(e => e.classList.toggle('active', e === btn));
          form.action = btn.dataset.action;
          input.name = btn.dataset.param;
          input.placeholder = 'Search with ' + btn.dataset.name + '...';
          try { localStorage.setItem('prism-engine', btn.dataset.name); } catch (e) {}
        }
        engs.forEach(e => e.addEventListener('click', () => setEngine(e)));
        try {
          const savedE = localStorage.getItem('prism-engine');
          if (savedE) { const f = engs.find(e => e.dataset.name === savedE); if (f) setEngine(f); }
        } catch (e) {}

        // Live clock & greeting
        const clockEl = document.getElementById('clock');
        const dateEl = document.getElementById('date');
        const greetEl = document.getElementById('greet');
        function tick() {
          const d = new Date();
          const h = d.getHours();
          clockEl.textContent = d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', hour12: false });
          dateEl.textContent = d.toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' }).toUpperCase();
          greetEl.textContent = h < 5 ? 'Late night exploring.' : h < 12 ? 'Good morning.' : h < 18 ? 'Good afternoon.' : 'Good evening.';
        }
        tick();
        setInterval(tick, 15000);
        </script>
        </body>
        </html>
    """.trimIndent()
}
