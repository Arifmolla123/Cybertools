/* Cyber Tools notifications: bell + panel + glass toast + phone notification.
   Remote notifications come from Firebase "notifications" node (public read),
   are saved into this device's localStorage (ct_notifications, latest 100),
   and auto-clear from Firebase once they are older than 1 day (24 hours) --
   the panel keeps showing the local copy after Firebase deletion.
   Local ones (VIP unlocked, expiry reminder) live only on this device. */
(function () {
  "use strict";
  var DB_URL = (typeof FIREBASE_CONFIG !== "undefined" && FIREBASE_CONFIG.databaseURL) ||
    "https://admin-panel-1946a-default-rtdb.firebaseio.com/";
  var ICONS = {
    tool: "fas fa-toolbox", vip: "fas fa-crown", announcement: "fas fa-bullhorn",
    update: "fas fa-cloud-arrow-down", offer: "fas fa-gift", chat: "fas fa-comments"
  };
  var DAY_MS = 86400000; /* 1 day: Firebase copy auto-clears after this */
  var remote = [], panelOpen = false, cleanupTried = {};

  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function safeIcon(i, type) {
    var v = String(i || "").trim();
    return /^[a-z0-9\- ]+$/i.test(v) && v ? v : (ICONS[type] || "fas fa-bell");
  }
  function lsGet(k, d) { try { var v = localStorage.getItem(k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } }
  function lsSet(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch (e) {} }
  function isVip() {
    try {
      if (localStorage.getItem("vip_status") !== "active") return false;
      var exp = localStorage.getItem("vip_expiry");
      return !exp || Date.now() < new Date(exp).getTime();
    } catch (e) { return false; }
  }
  /* Chat messages are phone/system notifications only. They must never
     enter the bell panel, badge, toast, or either bell localStorage store.
     Older builds saved some chat entries there, so identify and purge
     those legacy entries whenever the stores are read. */
  function isChatNotif(n) {
    if (!n) return false;
    return n.type === "chat" ||
      String(n.icon || "").indexOf("fa-comments") !== -1 ||
      String(n.id || "").indexOf("chat-") === 0;
  }
  function cleanBellStore(key, list) {
    var clean = (Array.isArray(list) ? list : []).filter(function (n) {
      return n && n.id && n.title && !isChatNotif(n);
    });
    if (Array.isArray(list) && clean.length !== list.length) lsSet(key, clean);
    return clean;
  }
  function localNotifs() { return cleanBellStore("ct_local_notifs", lsGet("ct_local_notifs", [])); }
  function readIds() { return lsGet("ct_notif_read", []); }
  function storedNotifs() {
    return cleanBellStore("ct_notifications", lsGet("ct_notifications", []));
  }
  /* Merge freshly fetched notifications into localStorage: deduplicated by
     id (fresh copy wins), newest first, capped at the latest 100. Read /
     unread state lives separately in ct_notif_read and is untouched. */
  function mergeStored(fetched) {
    var byId = {};
    storedNotifs().forEach(function (n) { byId[n.id] = n; });
    (fetched || []).forEach(function (n) {
      if (n && n.id && n.title && !isChatNotif(n)) byId[n.id] = n;
    });
    var merged = Object.keys(byId).map(function (k) { return byId[k]; })
      .sort(function (a, b) { return (b.createdAt || 0) - (a.createdAt || 0); })
      .slice(0, 100);
    lsSet("ct_notifications", merged);
    return merged;
  }
  /* Delete this notification's Firebase copy once it is older than 1 day.
     Called only after the local copy is saved, once per id per session. */
  function cleanupExpired(list) {
    var cutoff = Date.now() - DAY_MS;
    (list || []).forEach(function (n) {
      if (!n || !n.id || !(n.createdAt && n.createdAt < cutoff)) return;
      if (cleanupTried[n.id]) return;
      cleanupTried[n.id] = true;
      fetch(DB_URL + "notifications/" + encodeURIComponent(n.id) + ".json",
        { method: "DELETE" }).catch(function () { /* retried next session */ });
    });
  }
  function allNotifs() {
    var vip = isVip();
    return remote.filter(function (n) {
        return !isChatNotif(n) && (n.target !== "vip" || vip);
      })
      .concat(localNotifs())
      .filter(function (n) { return !isChatNotif(n); })
      .sort(function (a, b) { return (b.createdAt || 0) - (a.createdAt || 0); })
      .slice(0, 100);
  }
  function unreadCount() {
    var read = readIds();
    return allNotifs().filter(function (n) { return read.indexOf(n.id) === -1; }).length;
  }
  /* Mark everything currently listed as read and persist it. Union with
     previously read ids so nothing already read becomes unread again. */
  function markAllRead() {
    var read = readIds().slice();
    allNotifs().forEach(function (n) {
      if (read.indexOf(n.id) === -1) read.push(n.id);
    });
    lsSet("ct_notif_read", read.slice(-300));
  }
  function timeAgo(ts) {
    var s = Math.max(1, Math.floor((Date.now() - ts) / 1000));
    if (s < 60) return "just now";
    var m = Math.floor(s / 60); if (m < 60) return m + " min ago";
    var h = Math.floor(m / 60); if (h < 24) return h + (h === 1 ? " hour ago" : " hours ago");
    var d = Math.floor(h / 24); if (d < 30) return d + (d === 1 ? " day ago" : " days ago");
    return new Date(ts).toLocaleDateString();
  }

  /* ---------- styles ---------- */
  var css = document.createElement("style");
  css.textContent =
    "#ctBellWrap{position:relative;display:inline-flex;align-items:center;margin-right:18px;cursor:pointer}" +
    "#ctBellWrap .fa-bell{font-size:1.2rem;color:#fff;transition:.25s}" +
    "#ctBellWrap.ring .fa-bell{color:#00ff41;animation:ctRing .7s ease}" +
    "@keyframes ctRing{0%,100%{transform:rotate(0)}20%{transform:rotate(18deg)}40%{transform:rotate(-14deg)}60%{transform:rotate(9deg)}80%{transform:rotate(-6deg)}}" +
    "#ctBellBadge{position:absolute;top:-7px;right:-10px;background:linear-gradient(135deg,#ff3b3b,#ff7a18);color:#fff;" +
    "font-size:.62rem;font-weight:800;min-width:18px;height:18px;line-height:18px;text-align:center;border-radius:20px;" +
    "padding:0 5px;box-shadow:0 0 12px rgba(255,60,60,.8);display:none;animation:ctPop .35s ease}" +
    "@keyframes ctPop{from{transform:scale(.3)}to{transform:scale(1)}}" +
    "#ctNotifOverlay{position:fixed;inset:0;background:rgba(0,0,0,.72);backdrop-filter:blur(4px);z-index:5000;opacity:0;pointer-events:none;transition:.3s}" +
    "#ctNotifOverlay.open{opacity:1;pointer-events:auto}" +
    "#ctNotifPanel{position:fixed;top:0;right:0;bottom:0;width:min(360px,92vw);z-index:5001;transform:translateX(105%);" +
    "transition:transform .38s cubic-bezier(.22,1,.36,1);background:linear-gradient(180deg,rgba(8,20,10,.97),rgba(0,0,0,.98));" +
    "border-left:1px solid rgba(0,255,65,.45);box-shadow:-18px 0 50px rgba(0,0,0,.85),-4px 0 34px rgba(0,255,65,.14);" +
    "display:flex;flex-direction:column;color:#fff}" +
    "#ctNotifPanel.open{transform:none}" +
    ".ctnp-head{display:flex;align-items:center;justify-content:space-between;padding:20px 18px 14px;border-bottom:1px solid rgba(0,255,65,.22)}" +
    ".ctnp-head h3{font-size:1rem;letter-spacing:2px;color:#00ff41;text-shadow:0 0 14px rgba(0,255,65,.75)}" +
    ".ctnp-head button{background:rgba(0,255,65,.08);border:1px solid rgba(0,255,65,.4);color:#b6ffcb;border-radius:20px;" +
    "padding:7px 13px;font-size:.72rem;font-weight:700;cursor:pointer}" +
    ".ctnp-list{overflow-y:auto;padding:14px;flex:1}" +
    ".ctnp-chatrow{display:flex;align-items:center;gap:11px;padding:13px 18px;border-bottom:1px solid rgba(0,255,65,.18);cursor:pointer}" +
    ".ctnp-chatrow i{color:#00ff41;font-size:1.05rem}.ctnp-chatrow.off i{color:#777}" +
    ".ctnp-chatrow b{flex:1;font-size:.85rem}.ctnp-chatrow small{display:block;color:#999;font-size:.68rem;font-weight:400;margin-top:2px}" +
    ".ctnp-switch{width:42px;height:23px;border-radius:20px;background:#00ff41;position:relative;transition:.25s;flex:none;box-shadow:0 0 12px rgba(0,255,65,.5)}" +
    ".ctnp-switch::after{content:'';position:absolute;top:3px;left:22px;width:17px;height:17px;border-radius:50%;background:#000;transition:.25s}" +
    ".ctnp-chatrow.off .ctnp-switch{background:#333;box-shadow:none}.ctnp-chatrow.off .ctnp-switch::after{left:3px;background:#999}" +
    ".ctnp-item{display:flex;gap:12px;padding:14px;margin-bottom:11px;border-radius:16px;position:relative;overflow:hidden;" +
    "background:rgba(255,255,255,.045);border:1px solid rgba(0,255,65,.28);animation:ctSlideIn .45s ease both}" +
    "@keyframes ctSlideIn{from{opacity:0;transform:translateX(34px)}to{opacity:1;transform:none}}" +
    ".ctnp-item.unread{border-color:rgba(0,255,65,.75);box-shadow:0 0 20px rgba(0,255,65,.22)}" +
    ".ctnp-item.unread::after{content:'';position:absolute;top:12px;right:12px;width:8px;height:8px;border-radius:50%;" +
    "background:#00ff41;box-shadow:0 0 10px #00ff41}" +
    ".ctnp-item.gold{border-color:rgba(255,215,0,.65);background:linear-gradient(135deg,rgba(255,215,0,.14),rgba(255,255,255,.03));" +
    "box-shadow:0 0 22px rgba(255,215,0,.2)}" +
    ".ctnp-ic{width:44px;height:44px;flex:none;border-radius:13px;display:flex;align-items:center;justify-content:center;" +
    "background:#000;border:1px solid rgba(0,255,65,.5);color:#00ff41;font-size:1.15rem;box-shadow:0 0 14px rgba(0,255,65,.35)}" +
    ".ctnp-item.gold .ctnp-ic{border-color:gold;color:gold;box-shadow:0 0 16px rgba(255,215,0,.55)}" +
    ".ctnp-item h4{font-size:.88rem;margin-bottom:3px;padding-right:14px}" +
    ".ctnp-item p{font-size:.78rem;color:#bbb;line-height:1.45}" +
    ".ctnp-item small{display:block;margin-top:6px;color:#00ff41;font-size:.66rem;letter-spacing:.6px}" +
    ".ctnp-item.gold small{color:gold}" +
    ".ctnp-empty{text-align:center;color:#888;padding:46px 18px;font-size:.88rem;line-height:1.6}" +
    ".ctnp-empty i{font-size:2.4rem;color:rgba(0,255,65,.5);display:block;margin-bottom:14px}" +
    "#ctNotifToast{position:fixed;top:14px;left:50%;transform:translate(-50%,-140%);z-index:6000;width:min(380px,92vw);" +
    "display:flex;gap:12px;align-items:center;padding:14px 16px;border-radius:18px;cursor:pointer;color:#fff;" +
    "background:rgba(6,18,9,.82);backdrop-filter:blur(16px);-webkit-backdrop-filter:blur(16px);" +
    "border:1px solid rgba(0,255,65,.65);box-shadow:0 16px 44px rgba(0,0,0,.8),0 0 30px rgba(0,255,65,.3);" +
    "transition:transform .45s cubic-bezier(.22,1,.36,1)}" +
    "#ctNotifToast.show{transform:translate(-50%,0)}" +
    "#ctNotifToast.gold{border-color:rgba(255,215,0,.8);box-shadow:0 16px 44px rgba(0,0,0,.8),0 0 34px rgba(255,215,0,.45)}" +
    "#ctNotifToast .ctnp-ic{width:42px;height:42px}" +
    "#ctNotifToast.gold .ctnp-ic{border-color:gold;color:gold}" +
    "#ctNotifToast h4{font-size:.9rem;margin-bottom:2px}" +
    "#ctNotifToast p{font-size:.78rem;color:#c9c9c9;line-height:1.4}";
  document.head.appendChild(css);

  /* ---------- panel + toast DOM ---------- */
  var overlay = document.createElement("div"); overlay.id = "ctNotifOverlay";
  var panel = document.createElement("div"); panel.id = "ctNotifPanel";
  panel.innerHTML =
    '<div class="ctnp-head"><h3><i class="fas fa-bell"></i> NOTIFICATIONS</h3>' +
    '<span><button id="ctMarkRead">Mark all read</button> ' +
    '<button id="ctNotifClose"><i class="fas fa-xmark"></i></button></span></div>' +
    '<div class="ctnp-chatrow" id="ctGeneralNotifRow"><i class="fas fa-bell"></i>' +
    '<b>Notifications<small id="ctGeneralNotifState">On - new tools and offers will notify you</small></b>' +
    '<span class="ctnp-switch"></span></div>' +
    '<div class="ctnp-chatrow" id="ctChatNotifRow"><i class="fas fa-comments"></i>' +
    '<b>Chat notifications<small id="ctChatNotifState">On - phone notification only, not in the bell</small></b>' +
    '<span class="ctnp-switch"></span></div>' +
    '<div class="ctnp-list" id="ctNotifList"></div>';
  var toastEl = document.createElement("div"); toastEl.id = "ctNotifToast";
  document.body.appendChild(overlay);
  document.body.appendChild(panel);
  document.body.appendChild(toastEl);

  function renderPanel() {
    var read = readIds(), list = allNotifs(), box = document.getElementById("ctNotifList");
    if (!list.length) {
      box.innerHTML = '<div class="ctnp-empty"><i class="fas fa-bell-slash"></i>No notifications yet.<br>New tools and offers will appear here.</div>';
      return;
    }
    box.innerHTML = list.map(function (n, i) {
      var gold = n.type === "vip" || n.type === "offer";
      return '<div class="ctnp-item' + (gold ? " gold" : "") +
        (read.indexOf(n.id) === -1 ? " unread" : "") +
        '" style="animation-delay:' + Math.min(i * 55, 440) + 'ms">' +
        '<span class="ctnp-ic"><i class="' + safeIcon(n.icon, n.type) + '"></i></span>' +
        '<span><h4>' + esc(n.title) + '</h4><p>' + esc(n.message) + '</p>' +
        '<small>' + esc(timeAgo(n.createdAt || Date.now())) + '</small></span></div>';
    }).join("");
  }
  function updateBadge(ring) {
    var badge = document.getElementById("ctBellBadge");
    if (!badge) return;
    var n = unreadCount();
    badge.textContent = n > 99 ? "99+" : String(n);
    badge.style.display = n ? "block" : "none";
    if (ring && n) {
      var wrap = document.getElementById("ctBellWrap");
      if (wrap) { wrap.classList.remove("ring"); void wrap.offsetWidth; wrap.classList.add("ring"); }
    }
  }
  function openPanel() {
    panelOpen = true; renderPanel();
    overlay.classList.add("open"); panel.classList.add("open");
    /* Viewing the panel = read. Clear the red badge immediately and
       persist, then refresh the dots once the user has seen them. */
    markAllRead(); updateBadge(false);
    setTimeout(function () { if (panelOpen) renderPanel(); }, 900);
  }
  function closePanel() {
    panelOpen = false;
    overlay.classList.remove("open"); panel.classList.remove("open");
  }
  overlay.onclick = closePanel;
  document.getElementById("ctNotifClose").onclick = closePanel;
  document.getElementById("ctMarkRead").onclick = function () {
    markAllRead();
    renderPanel(); updateBadge(false);
  };
  var bell = document.getElementById("ctBellWrap");
  if (bell) bell.addEventListener("click", openPanel);
  window.ctOpenNotifications = openPanel;

  /* ---------- toast + phone notification ---------- */
  var toastTimer = null;
  window.ctToastNotif = function (title, message, type) {
    var gold = type === "vip" || type === "offer";
    toastEl.className = gold ? "gold" : "";
    toastEl.innerHTML = '<span class="ctnp-ic"><i class="' + safeIcon("", type) + '"></i></span>' +
      '<span><h4>' + esc(title) + '</h4><p>' + esc(message) + '</p></span>';
    requestAnimationFrame(function () { toastEl.classList.add("show"); });
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.classList.remove("show"); }, 4600);
    toastEl.onclick = function () { toastEl.classList.remove("show"); openPanel(); };
  };
  function systemNotify(title, message, type) {
    try {
      if (window.AndroidNotify && AndroidNotify.show) {
        AndroidNotify.show(String(title || ""), String(message || ""), String(type || ""));
        return true;
      }
    } catch (e) {}
    return false;
  }

  /* Local notification (this device only): VIP unlocked, expiry reminder. */
  window.ctNotifyLocal = function (type, title, message, systemToo) {
    if (type === "chat") {
      /* System/phone notification only: no bell store, badge, panel,
         ring animation, or in-app toast for chat messages. */
      if (chatNotifOn() && systemToo !== false) systemNotify(title, message, "chat");
      return;
    }
    var list = localNotifs();
    list.unshift({
      id: "local-" + Date.now() + "-" + Math.random().toString(36).slice(2, 7),
      type: type, title: title, message: message, icon: ICONS[type] || "fas fa-bell",
      createdAt: Date.now(), target: "all"
    });
    lsSet("ct_local_notifs", list.slice(0, 20));
    if (panelOpen) markAllRead();
    updateBadge(true);
    if (panelOpen) renderPanel();
    if (type !== "chat" && !generalNotifOn()) return; /* saved silently */
    window.ctToastNotif(title, message, type);
    if (systemToo) systemNotify(title, message, type);
  };

  /* Panel and badge read from localStorage first, so notifications stay
     visible offline and after their Firebase copy auto-clears. */
  remote = storedNotifs();

  /* ---------- remote fetch + polling ---------- */
  function fetchRemote() {
    return fetch(DB_URL + "notifications.json")
      .then(function (r) { return r.ok ? r.json() : null; })
      .then(function (val) {
        if (!val) {
          /* Firebase empty (all auto-cleared): local copies stay visible. */
          remote = storedNotifs();
          if (panelOpen) markAllRead();
          updateBadge(false);
          if (panelOpen) renderPanel();
          return;
        }
        var fetched = Object.keys(val).map(function (k) {
          var o = { id: k }; for (var p in val[k]) o[p] = val[k][p]; return o;
        }).filter(function (n) { return n.title && !isChatNotif(n); })
          .sort(function (a, b) { return (b.createdAt || 0) - (a.createdAt || 0); });
        /* Save to localStorage first, then auto-clear >1 day Firebase copies. */
        remote = mergeStored(fetched);
        cleanupExpired(fetched);
        var maxTs = fetched.reduce(function (m, n) { return Math.max(m, n.createdAt || 0); }, 0);
        var lastSeen = lsGet("ct_notif_last_seen", null);
        if (lastSeen === null) {
          /* First install: old notifications only count on the badge,
             never flood the phone notification bar. */
          lsSet("ct_notif_last_seen", maxTs);
        } else {
          var fresh = fetched.filter(function (n) {
            return (n.createdAt || 0) > lastSeen &&
              (n.createdAt || 0) >= Date.now() - DAY_MS &&
              (n.target !== "vip" || isVip());
          }).sort(function (a, b) { return (a.createdAt || 0) - (b.createdAt || 0); });
          fresh.forEach(function (n) {
            if (!generalNotifOn()) return; /* bell panel only */
            if (!systemNotify(n.title, n.message, n.type)) {
              window.ctToastNotif(n.title, n.message, n.type);
            }
          });
          if (maxTs > lastSeen) lsSet("ct_notif_last_seen", maxTs);
        }
        if (panelOpen) markAllRead();
        updateBadge(false);
        if (panelOpen) renderPanel();
      })
      .catch(function () { /* offline: badge keeps last known state */ });
  }

  /* ---------- chat notification toggle + background chat check ----------
     Chat lives in a different Firebase project (Firestore). While the user
     is on other app pages, poll its latest messages lightly (60s) and
     notify only if the toggle is ON. The chat page itself handles live
     messages; a shared ct_chat_last_notified marker prevents doubles. */
  function chatNotifOn() {
    try { return localStorage.getItem("ct_chat_notif") !== "off"; } catch (e) { return true; }
  }
  window.ctChatNotifOn = chatNotifOn;
  /* General notifications toggle (Settings page + bell panel), default ON.
     OFF = no toast / phone notification for tool, VIP, offer, announcement
     and update alerts; they still save silently into the bell panel. */
  function generalNotifOn() {
    try { return localStorage.getItem("ct_notif_general") !== "off"; } catch (e) { return true; }
  }
  window.ctGeneralNotifOn = generalNotifOn;
  /* Sync toggles to the native background checker (SharedPreferences),
     so notifications outside the app obey the same switches. */
  function syncNative() {
    try {
      if (!window.AndroidNotify) return;
      if (AndroidNotify.setGeneralEnabled) AndroidNotify.setGeneralEnabled(generalNotifOn());
      if (AndroidNotify.setChatEnabled) AndroidNotify.setChatEnabled(chatNotifOn());
      if (AndroidNotify.setVipActive) AndroidNotify.setVipActive(isVip());
    } catch (e) {}
  }
  window.ctSyncNativeNotif = syncNative;
  window.ctSetGeneralNotif = function (on) {
    try { localStorage.setItem("ct_notif_general", on ? "on" : "off"); } catch (e) {}
    renderGeneralRow(); syncNative();
  };
  window.ctSetChatNotif = function (on) {
    try { localStorage.setItem("ct_chat_notif", on ? "on" : "off"); } catch (e) {}
    renderChatRow(); syncNative();
  };
  function renderChatRow() {
    var row = document.getElementById("ctChatNotifRow");
    if (!row) return;
    var on = chatNotifOn();
    row.classList.toggle("off", !on);
    document.getElementById("ctChatNotifState").textContent = on
      ? "On - phone notification only, not in the bell"
      : "Off - chat messages will stay silent";
  }
  function renderGeneralRow() {
    var row = document.getElementById("ctGeneralNotifRow");
    if (!row) return;
    var on = generalNotifOn();
    row.classList.toggle("off", !on);
    document.getElementById("ctGeneralNotifState").textContent = on
      ? "On - new tools and offers will notify you"
      : "Off - only the bell panel will collect them";
  }
  var generalRow = document.getElementById("ctGeneralNotifRow");
  if (generalRow) generalRow.onclick = function () {
    window.ctSetGeneralNotif(!generalNotifOn());
  };
  renderGeneralRow();
  var chatRow = document.getElementById("ctChatNotifRow");
  if (chatRow) chatRow.onclick = function () {
    window.ctSetChatNotif(!chatNotifOn());
  };
  renderChatRow();

  var CHAT_REST = "https://firestore.googleapis.com/v1/projects/cyber-toolbox-chat" +
    "/databases/(default)/documents/groups/cyberToolGroup/messages" +
    "?orderBy=timestamp%20desc&pageSize=5";
  function fieldVal(f) {
    if (!f) return null;
    return f.stringValue != null ? f.stringValue
      : f.timestampValue != null ? new Date(f.timestampValue).getTime()
      : f.booleanValue != null ? f.booleanValue : null;
  }
  function checkChat() {
    if (/chat\.html$/.test(location.pathname)) return; /* chat page is live */
    fetch(CHAT_REST).then(function (r) { return r.ok ? r.json() : null; })
      .then(function (val) {
        if (!val || !val.documents || !val.documents.length) return;
        var msgs = val.documents.map(function (d) {
          var f = d.fields || {};
          return {
            id: String(d.name || "").split("/").pop(),
            text: fieldVal(f.text), senderId: fieldVal(f.senderId),
            senderName: fieldVal(f.senderName), ts: fieldVal(f.timestamp) || 0
          };
        }).sort(function (a, b) { return a.ts - b.ts; });
        var last = lsGet("ct_chat_last_notified", null);
        var newest = msgs[msgs.length - 1];
        if (!last) { /* first run: baseline only, never flood history */
          lsSet("ct_chat_last_notified", { id: newest.id, ts: newest.ts });
          return;
        }
        if (!chatNotifOn()) {
          /* OFF means nothing now and no old-message flood when turned
             back on: silently advance the shared marker. */
          if (newest.ts > (last.ts || 0)) {
            lsSet("ct_chat_last_notified", { id: newest.id, ts: newest.ts });
          }
          return;
        }
        var myId = null;
        try { myId = localStorage.getItem("chatUserId"); } catch (e) {}
        msgs.forEach(function (m) {
          if (m.ts <= (last.ts || 0) || m.id === last.id) return;
          if (myId && m.senderId === myId) return;
          window.ctNotifyLocal("chat", "💬 " + (m.senderName || "Cyber Tools Chat"),
            String(m.text || "").slice(0, 90), true);
        });
        if (newest.ts > (last.ts || 0)) {
          lsSet("ct_chat_last_notified", { id: newest.id, ts: newest.ts });
        }
      }).catch(function () { /* offline / rules: stay silent */ });
  }
  syncNative();
  fetchRemote();
  checkChat();
  setInterval(function () { fetchRemote(); checkChat(); }, 60000);
  document.addEventListener("visibilitychange", function () {
    if (!document.hidden) { fetchRemote(); checkChat(); }
  });

  /* ---------- VIP expiry reminder, once per day ---------- */
  try {
    if (isVip()) {
      var exp = localStorage.getItem("vip_expiry");
      if (exp) {
        var daysLeft = Math.ceil((new Date(exp).getTime() - Date.now()) / 86400000);
        var today = new Date().toDateString();
        if (daysLeft >= 0 && daysLeft <= 3 &&
            localStorage.getItem("ct_vip_remind_date") !== today) {
          localStorage.setItem("ct_vip_remind_date", today);
          setTimeout(function () {
            window.ctNotifyLocal("vip", "VIP Expiring Soon",
              daysLeft === 0 ? "Your VIP expires today. Renew to keep VIP tools unlocked."
                : "Your VIP expires in " + daysLeft + (daysLeft === 1 ? " day." : " days.") +
                  " Renew to keep VIP tools unlocked.", true);
          }, 1600);
        }
      }
    }
  } catch (e) {}
  updateBadge(false);
})();
