package com.prism.browser

/**
 * Lean start page. Compared with the old one: no fixed-attachment background,
 * no backdrop-filter on the tiles (glass is faked with gradients and inset highlights),
 * fonts load without blocking first paint, and the duplicate brand/footer are gone.
 */
object StartPage {
    private val sites = listOf(
        "google.com" to "Google", "youtube.com" to "YouTube", "github.com" to "GitHub",
        "wikipedia.org" to "Wikipedia", "reddit.com" to "Reddit", "instagram.com" to "Instagram",
        "chatgpt.com" to "ChatGPT", "x.com" to "X"
    )
    private val walls = listOf(
        "Alpine" to "photo-1470770841072-f978cf4d019e",
        "Golden" to "photo-1470252649378-9c29740c9fa8",
        "Coast" to "photo-1500375592092-40eb2168fd21",
        "Forest" to "photo-1448375240586-882707db888b",
        "Night" to "photo-1519681393784-d120267933ba"
    )

    private fun photo(id: String, w: Int, q: Int) =
        "https://images.unsplash.com/" + id + "?auto=format&fit=crop&w=" + w + "&q=" + q

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun html(saved: List<Pair<String, String>>): String {
        val tiles = sites.joinToString("") { (d, n) ->
            "<a class=\"glass tile\" href=\"https://www." + d + "\"><img src=\"https://www.google.com/s2/favicons?domain=" + d + "&sz=64\" alt=\"\"><span>" + n + "</span></a>"
        }
        val shots = walls.joinToString("") { (n, id) ->
            "<button class=\"wall\" data-n=\"" + n + "\" data-u=\"" + photo(id, 1000, 75) + "\" style=\"background-image:url('" + photo(id, 160, 60) + "')\" aria-label=\"" + n + "\"></button>"
        }
        val links = saved.filter { it.second.startsWith("http") }.take(6)
        val chips = if (links.isEmpty()) "" else
            "<h2>Saved</h2><div class=\"chips\">" + links.joinToString("") { (t, u) ->
                "<a class=\"glass chip\" href=\"" + esc(u) + "\">" + esc(t) + "</a>"
            } + "</div>"
        return """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1">
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=DM+Sans:wght@400;500;600&family=Space+Grotesk:wght@600;700&display=swap" media="print" onload="this.media='all'">
<style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;min-height:100%;background:#11131b;font-family:'DM Sans',system-ui,sans-serif;color:#fff}
#bg{position:fixed;inset:0;background:#171a26 center/cover no-repeat;transform:translateZ(0)}
#bg:after{content:'';position:absolute;inset:0;background:linear-gradient(180deg,#080a1157,#080a1191 45%,#080a11e0)}
main{position:relative;max-width:680px;margin:auto;padding:15vh 22px 44px}
.date{margin:0 0 6px;font-size:13px;color:#ffffffb8}
h1{margin:0 0 24px;font:600 clamp(28px,8vw,40px)/1.1 'Space Grotesk',system-ui,sans-serif;letter-spacing:-1.3px}
h2{margin:30px 2px 12px;font:600 14px 'Space Grotesk',system-ui,sans-serif;color:#ffffffd9}
.glass{border-radius:20px;background:linear-gradient(155deg,#ffffff3d,#ffffff0f 55%,#ffffff1f);box-shadow:inset 0 1px 0 #ffffff99,inset 0 -1px 0 #ffffff29,inset 1px 0 0 #ffffff33,inset -1px 0 0 #ffffff1a,0 10px 28px #0000003d}
.search{display:flex;align-items:center;gap:12px;height:58px;padding:0 18px;backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px)}
.search svg{width:19px;height:19px;flex:none;opacity:.85}
.search input{flex:1;min-width:0;border:0;outline:0;background:none;color:#fff;font:500 15px 'DM Sans',system-ui,sans-serif}
.search input::placeholder{color:#ffffffb0}
.grid{display:grid;grid-template-columns:repeat(4,1fr);gap:10px}
.tile{min-height:88px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:8px;color:#fff;text-decoration:none;font-size:11px;font-weight:600;transition:transform .25s cubic-bezier(.3,1.6,.5,1)}
.tile:active{transform:scale(1.06)}
.tile img{width:27px;height:27px;border-radius:8px;background:#fff;padding:3px;object-fit:contain}
.chips{display:flex;flex-wrap:wrap;gap:8px}
.chip{max-width:100%;padding:10px 16px;border-radius:999px;color:#fff;text-decoration:none;font-size:13px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.walls{display:flex;gap:10px;overflow-x:auto;padding:3px 2px 8px;scrollbar-width:none}
.walls::-webkit-scrollbar{display:none}
.wall{flex:none;width:84px;height:56px;padding:0;border:2px solid #ffffff55;border-radius:16px;background:center/cover}
.wall.on{border-color:#d3c5ff;box-shadow:0 0 0 3px #bdaaff4d}
@media(min-width:600px){.grid{gap:13px}.tile{min-height:104px;font-size:12px}}
@media(prefers-reduced-motion:reduce){.tile{transition:none}}
</style></head><body>
<div id="bg"></div>
<main>
<p class="date" id="d"></p>
<h1>A little space to explore.</h1>
<form class="glass search" action="https://www.google.com/search" method="get">
<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><circle cx="11" cy="11" r="7.2"/><path d="m16.5 16.5 4 4"/></svg>
<input name="q" autocomplete="off" placeholder="Search the web" aria-label="Search the web"></form>
<h2>Quick access</h2><div class="grid">""" + tiles + """</div>
""" + chips + """
<h2>Wallpaper</h2><div class="walls">""" + shots + """</div>
</main>
<script>
const bg=document.getElementById('bg'),W=[...document.querySelectorAll('.wall')];
function pick(b){bg.style.backgroundImage='url("'+b.dataset.u+'")';W.forEach(w=>w.classList.toggle('on',w===b));try{localStorage.setItem('prism-wallpaper',b.dataset.n)}catch(e){}}
W.forEach(w=>w.onclick=()=>pick(w));
let s=null;try{s=localStorage.getItem('prism-wallpaper')}catch(e){}
pick(W.find(w=>w.dataset.n===s)||W[0]);
document.getElementById('d').textContent=new Date().toLocaleDateString(undefined,{weekday:'long',month:'long',day:'numeric'});
</script></body></html>"""
    }
}
