/* Cyber Tools — Favorites (heart) shared logic.
   Stored in localStorage "ct_favorites" as an array of
   {url, title, icon, desc, vip, category, addedAt}.
   Matching is by url, so favorites survive tool list updates:
   pages render title/icon from the current merged tool list and
   simply skip favorites whose tool was deleted/hidden. */
(function () {
  "use strict";
  var KEY = "ct_favorites";

  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  function list() {
    try {
      var v = JSON.parse(localStorage.getItem(KEY) || "[]");
      if (!Array.isArray(v)) return [];
      return v.filter(function (f) { return f && f.url; });
    } catch (e) { return []; }
  }
  function save(items) {
    try { localStorage.setItem(KEY, JSON.stringify(items)); } catch (e) {}
  }
  function isFav(url) {
    return list().some(function (f) { return f.url === url; });
  }
  function count() { return list().length; }

  /* ---- styles (injected once) ---- */
  if (!document.getElementById("ctFavStyle")) {
    var st = document.createElement("style");
    st.id = "ctFavStyle";
    st.textContent =
      /* Fixed top-right corner inside every card, same size everywhere.
         Circular glass background, icon perfectly centered, 36px tap target. */
      ".fav-btn{position:absolute;top:8px;right:8px;background:rgba(10,10,10,.62);" +
      "backdrop-filter:blur(6px);-webkit-backdrop-filter:blur(6px);" +
      /* Unfavorited: subtle outline in the tool's own theme color —
         normal tools green neon, VIP tools gold. */
      "border:1px solid rgba(0,255,65,.38);color:rgba(0,255,65,.55);padding:0;margin:0;" +
      "width:36px;height:36px;min-width:36px;border-radius:50%;display:flex;align-items:center;justify-content:center;" +
      "font-size:.95rem;line-height:1;cursor:pointer;z-index:6;flex-shrink:0;-webkit-tap-highlight-color:transparent;" +
      "box-shadow:0 2px 10px rgba(0,0,0,.55);transition:color .2s,border-color .2s,box-shadow .2s}" +
      ".fav-btn i{display:block;line-height:1}" +
      ".fav-btn i{pointer-events:none}" +
      /* Favorited normal tool: filled green neon heart with glow. */
      ".fav-btn.is-fav{color:#00ff41;border-color:rgba(0,255,65,.85);" +
      "box-shadow:0 0 12px rgba(0,255,65,.55),inset 0 0 8px rgba(0,255,65,.28)}" +
      ".fav-btn.is-fav i{text-shadow:0 0 10px rgba(0,255,65,.95)}" +
      /* VIP tool heart: gold outline when unfavorited, filled gold glow when favorited. */
      ".fav-btn.fav-vip{border-color:rgba(255,215,0,.45);color:rgba(255,215,0,.6)}" +
      ".fav-btn.fav-vip.is-fav{color:#ffd700;border-color:rgba(255,215,0,.9);" +
      "box-shadow:0 0 12px rgba(255,215,0,.6),inset 0 0 8px rgba(255,215,0,.3)}" +
      ".fav-btn.fav-vip.is-fav i{text-shadow:0 0 10px rgba(255,215,0,.95)}" +
      "@keyframes favPop{0%{transform:scale(1)}40%{transform:scale(1.45)}70%{transform:scale(.88)}100%{transform:scale(1)}}" +
      ".fav-btn.fav-pop{animation:favPop .38s ease}" +
      /* Home grid cards: heart top-right, VIP badge moves to top-left so
         the two never overlap; centered icon/title stay clear below. */
      ".tool-card .vip-badge{right:auto;left:8px}" +
      /* List cards (popular/vip/favorites): reserve right padding so title
         and description never run under the heart; lock/arrow sit neatly
         at the bottom-right, vertically clear of the heart. */
      ".trending-card{padding-right:60px}" +
      ".trending-card .lock-icon,.trending-card .arrow-right{position:absolute;right:18px;bottom:14px;margin:0}" +
      ".fav-count-badge{background:#ff2e63;color:#fff;border-radius:20px;padding:1px 8px;" +
      "font-size:.65rem;font-weight:bold;margin-left:auto;box-shadow:0 0 10px rgba(255,46,99,.6)}" +
      "#ctFavToast{position:fixed;left:50%;bottom:95px;transform:translateX(-50%) translateY(20px);" +
      "background:#141414;color:#fff;border:1px solid rgba(0,255,65,.55);padding:11px 18px;" +
      "border-radius:12px;font-size:.82rem;opacity:0;pointer-events:none;transition:.25s;z-index:4000;" +
      "max-width:88vw;text-align:center;box-shadow:0 0 18px rgba(0,255,65,.35)}" +
      "#ctFavToast.show{opacity:1;transform:translateX(-50%)}" +
      "#ctFavToast i{color:#00ff41;margin-right:7px}" +
      "#ctFavToast.fav-toast-vip{border-color:rgba(255,215,0,.65);box-shadow:0 0 18px rgba(255,215,0,.4)}" +
      "#ctFavToast.fav-toast-vip i{color:#ffd700}";
    (document.head || document.documentElement).appendChild(st);
  }

  var toastTimer = null;
  function toast(msg, vip) {
    var t = document.getElementById("ctFavToast");
    if (!t) {
      t = document.createElement("div");
      t.id = "ctFavToast";
      document.body.appendChild(t);
    }
    t.className = vip ? "fav-toast-vip" : "";
    t.innerHTML = '<i class="fas fa-heart"></i>' + esc(msg);
    t.classList.add("show");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.classList.remove("show"); }, 1800);
  }

  function updateBadges() {
    var n = count();
    document.querySelectorAll("[data-fav-count]").forEach(function (el) {
      el.textContent = n;
      el.style.display = n ? "" : "none";
    });
  }

  /* Heart button HTML for a tool card. Tool snapshot rides in data-*
     attributes so the toggle handler needs no page-side lookup. */
  function heartHTML(tool) {
    if (!tool || !tool.url) return "";
    var fav = isFav(tool.url);
    return '<button type="button" class="fav-btn' + (tool.vip === true ? " fav-vip" : "") + (fav ? " is-fav" : "") + '"' +
      ' aria-label="' + (fav ? "Remove from favorites" : "Add to favorites") + '"' +
      ' data-fav-url="' + esc(tool.url) + '"' +
      ' data-fav-title="' + esc(tool.title || "") + '"' +
      ' data-fav-icon="' + esc(tool.icon || "") + '"' +
      ' data-fav-desc="' + esc(tool.desc || "") + '"' +
      ' data-fav-category="' + esc(tool.category || "") + '"' +
      ' data-fav-vip="' + (tool.vip === true ? "1" : "") + '">' +
      '<i class="' + (fav ? "fas" : "far") + ' fa-heart"></i></button>';
  }

  function paintHearts(url) {
    var fav = isFav(url);
    document.querySelectorAll(".fav-btn").forEach(function (b) {
      if (b.getAttribute("data-fav-url") !== url) return;
      b.classList.toggle("is-fav", fav);
      b.setAttribute("aria-label", fav ? "Remove from favorites" : "Add to favorites");
      var i = b.querySelector("i");
      if (i) i.className = (fav ? "fas" : "far") + " fa-heart";
    });
  }

  function toggle(tool) {
    var items = list();
    var idx = -1;
    items.forEach(function (f, i) { if (f.url === tool.url) idx = i; });
    var added;
    if (idx !== -1) { items.splice(idx, 1); added = false; }
    else {
      items.push({
        url: tool.url,
        title: tool.title || "",
        icon: tool.icon || "",
        desc: tool.desc || "",
        category: tool.category || "",
        vip: tool.vip === true,
        addedAt: Date.now()
      });
      added = true;
    }
    save(items);
    paintHearts(tool.url);
    updateBadges();
    toast(added ? "Added to favorites" : "Removed from favorites", tool.vip === true);
    try {
      document.dispatchEvent(new CustomEvent("ct-favorites-changed", {
        detail: { url: tool.url, added: added, count: items.length }
      }));
    } catch (e) {}
    return added;
  }

  /* Capture phase: heart tap must never open the tool / VIP modal. */
  document.addEventListener("click", function (e) {
    var btn = e.target.closest ? e.target.closest(".fav-btn") : null;
    if (!btn) return;
    e.preventDefault();
    e.stopPropagation();
    if (e.stopImmediatePropagation) e.stopImmediatePropagation();
    toggle({
      url: btn.getAttribute("data-fav-url") || "",
      title: btn.getAttribute("data-fav-title") || "",
      icon: btn.getAttribute("data-fav-icon") || "",
      desc: btn.getAttribute("data-fav-desc") || "",
      category: btn.getAttribute("data-fav-category") || "",
      vip: btn.getAttribute("data-fav-vip") === "1"
    });
    btn.classList.remove("fav-pop");
    void btn.offsetWidth;
    btn.classList.add("fav-pop");
  }, true);

  window.CTFav = {
    list: list,
    isFav: isFav,
    count: count,
    toggle: toggle,
    heartHTML: heartHTML,
    updateBadges: updateBadges,
    toast: toast
  };

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", updateBadges);
  } else updateBadges();
})();
