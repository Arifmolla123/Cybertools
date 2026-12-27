/* Cyber Tools app version + force-update popup.
   APK build-এর সময় GitHub Actions নিজে থেকে code বাড়িয়ে দেয় (100 + run number); এখানকার মান শুধু default
   (যেমন 1.0.1 / 101), তারপর Actions শেষ হলে Admin প্যানেলের APP UPDATE
   অংশে ঠিক একই version code বসিয়ে Force Update চালু করে Save করো।
   পুরোনো অ্যাপে তখন এই popup আসবে এবং update না করলে অ্যাপ চলবে না। */
const APP_VERSION = "1.0.1";
const APP_VERSION_CODE = 101;
window.APP_VERSION = APP_VERSION;
window.APP_VERSION_CODE = APP_VERSION_CODE;

(function () {
  "use strict";
  var DEFAULT_APK_URL =
    "https://github.com/Arifmolla123/Cybertools/releases/latest/download/CyberTools.apk";
  var DB_URL = (typeof FIREBASE_CONFIG !== "undefined" && FIREBASE_CONFIG.databaseURL) ||
    "https://admin-panel-1946a-default-rtdb.firebaseio.com/";
  var shownCode = 0, forceActive = false, checking = false, laterCode = 0;
  try {
    if (window.AndroidNotify && AndroidNotify.setVersionCode) {
      AndroidNotify.setVersionCode(APP_VERSION_CODE);
    }
  } catch (e) {}

  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>\"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c];
    });
  }
  function lsGet(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
  function lsSet(k, v) { try { localStorage.setItem(k, String(v)); } catch (e) {} }
  function ssGet(k) { try { return sessionStorage.getItem(k); } catch (e) { return null; } }
  function ssSet(k, v) { try { sessionStorage.setItem(k, String(v)); } catch (e) {} }

  /* ---------- popup styles ---------- */
  var css = document.createElement("style");
  css.textContent =
    "#ctUpdateOverlay{position:fixed;inset:0;z-index:99999;display:flex;align-items:center;justify-content:center;" +
    "padding:22px;background:radial-gradient(ellipse at 50% 30%,rgba(0,255,65,.16),transparent 60%),rgba(0,0,0,.92);" +
    "backdrop-filter:blur(6px);-webkit-backdrop-filter:blur(6px);opacity:0;transition:opacity .35s ease}" +
    "#ctUpdateOverlay.show{opacity:1}" +
    ".ctup-card{width:min(380px,94vw);text-align:center;color:#fff;position:relative;overflow:hidden;" +
    "background:linear-gradient(180deg,rgba(8,24,12,.97),rgba(0,0,0,.98));border:1px solid rgba(0,255,65,.65);" +
    "border-radius:26px;padding:38px 26px 28px;box-shadow:0 30px 80px rgba(0,0,0,.9),0 0 44px rgba(0,255,65,.35);" +
    "animation:ctUpIn .55s cubic-bezier(.22,1,.36,1) both}" +
    "@keyframes ctUpIn{from{opacity:0;transform:translateY(46px) scale(.94)}to{opacity:1;transform:none}}" +
    ".ctup-card::after{content:'';position:absolute;left:0;right:0;height:70px;top:-80px;pointer-events:none;" +
    "background:linear-gradient(180deg,transparent,rgba(0,255,65,.14),transparent);animation:ctUpScan 2.6s linear infinite}" +
    "@keyframes ctUpScan{to{transform:translateY(560px)}}" +
    ".ctup-rocket{width:96px;height:96px;margin:0 auto 20px;position:relative;display:flex;align-items:center;justify-content:center}" +
    ".ctup-rocket img{width:72px;height:72px;border-radius:50%;object-fit:cover;display:block;" +
    "border:2px solid rgba(0,255,65,.75);box-shadow:0 0 26px rgba(0,255,65,.65);animation:ctUpFloat 1.8s ease-in-out infinite}" +
    "@keyframes ctUpFloat{0%,100%{transform:translateY(4px) rotate(-4deg)}50%{transform:translateY(-7px) rotate(4deg)}}" +
    ".ctup-ring{position:absolute;inset:0;border-radius:50%;border:2px dashed rgba(0,255,65,.55);animation:ctUpSpin 9s linear infinite}" +
    ".ctup-ring.r2{inset:9px;border-color:rgba(0,190,255,.5);animation-direction:reverse;animation-duration:6s}" +
    "@keyframes ctUpSpin{to{transform:rotate(360deg)}}" +
    ".ctup-card h2{font-size:1.45rem;letter-spacing:1px;margin-bottom:8px;color:#00ff41;" +
    "text-shadow:0 0 18px rgba(0,255,65,.8)}" +
    ".ctup-ver{display:inline-block;background:rgba(0,255,65,.1);border:1px solid rgba(0,255,65,.55);color:#b6ffcb;" +
    "border-radius:20px;padding:5px 16px;font-size:.78rem;font-weight:800;letter-spacing:1px;margin-bottom:14px}" +
    ".ctup-msg{font-size:.92rem;color:#cfcfcf;line-height:1.6;margin-bottom:24px}" +
    ".ctup-now{display:block;width:100%;border:none;cursor:pointer;border-radius:16px;padding:16px;" +
    "font-size:1.05rem;font-weight:900;letter-spacing:1px;color:#001b06;" +
    "background:linear-gradient(135deg,#00ff41,#00c853);box-shadow:0 12px 34px rgba(0,255,65,.45);" +
    "animation:ctUpPulse 1.6s ease-in-out infinite}" +
    "@keyframes ctUpPulse{0%,100%{box-shadow:0 12px 30px rgba(0,255,65,.35)}50%{box-shadow:0 12px 46px rgba(0,255,65,.75)}}" +
    ".ctup-now:active{transform:scale(.97)}" +
    ".ctup-later{display:block;width:100%;margin-top:12px;background:transparent;cursor:pointer;border-radius:16px;" +
    "padding:13px;font-size:.92rem;font-weight:700;color:#b6ffcb;border:1px solid rgba(0,255,65,.45)}" +
    ".ctup-bar{height:10px;border-radius:8px;background:rgba(255,255,255,.1);overflow:hidden;margin:0 0 16px;display:none}" +
    ".ctup-bar i{display:block;height:100%;width:0;border-radius:8px;background:linear-gradient(90deg,#00ff41,#00c853);box-shadow:0 0 16px rgba(0,255,65,.8);transition:width .5s ease}" +
    ".ctup-now:disabled{opacity:.75;animation:none}" +
    ".ctup-note{margin-top:16px;font-size:.72rem;color:#8a8a8a;line-height:1.5}";
  document.head.appendChild(css);

  /* Back button trap: while a forced popup is up, Back goes nowhere. */
  function trapBack() {
    try { history.pushState({ ctUpdate: 1 }, "", location.href); } catch (e) {}
  }
  window.addEventListener("popstate", function () {
    if (forceActive) trapBack();
  });

  function notifyOnce(code, version, message) {
    if (lsGet("ct_update_notified_code") === String(code)) return;
    lsSet("ct_update_notified_code", code);
    var title = "Update Available";
    var msg = message || ("Cyber Tools " + version + " is ready. Please update the app.");
    try {
      if (window.AndroidNotify && window.AndroidNotify.show) window.AndroidNotify.show(title, msg, "update");
    } catch (e) {}
    /* Bell entry (local) -- without a second toast, the popup is already up. */
    try {
      var list = JSON.parse(localStorage.getItem("ct_local_notifs") || "[]");
      if (!Array.isArray(list)) list = [];
      list.unshift({
        id: "local-update-" + code, type: "update", title: title, message: msg,
        icon: "fas fa-rocket", createdAt: Date.now(), target: "all"
      });
      localStorage.setItem("ct_local_notifs", JSON.stringify(list.slice(0, 20)));
    } catch (e) {}
  }

  function showPopup(upd) {
    var code = Number(upd.latestCode) || 0;
    if (shownCode === code && document.getElementById("ctUpdateOverlay")) return;
    var old = document.getElementById("ctUpdateOverlay");
    if (old) old.remove();
    shownCode = code;
    forceActive = upd.force === true;
    var version = String(upd.latestVersion || "").trim() || ("v" + code);
    var message = String(upd.message || "").trim() ||
      "A new version of Cyber Tools is ready with new tools and improvements. Please update to continue.";
    var apkUrl = String(upd.apkUrl || "").trim();
    if (!/^https:\/\//i.test(apkUrl)) apkUrl = DEFAULT_APK_URL;

    var overlay = document.createElement("div");
    overlay.id = "ctUpdateOverlay";
    overlay.innerHTML =
      '<div class="ctup-card" role="alertdialog" aria-modal="true" aria-label="Update Available">' +
      '<div class="ctup-rocket"><span class="ctup-ring"></span><span class="ctup-ring r2"></span>' +
      '<img src="assets/logo.png" alt="Cyber Tools" onerror="this.onerror=null;this.src=\'icon.png\';"></div>' +
      "<h2>Update Available</h2>" +
      '<span class="ctup-ver">NEW VERSION ' + esc(version) + "</span>" +
      '<p class="ctup-msg">' + esc(message) + "</p>" +
      '<div class="ctup-bar" id="ctUpdateBar"><i id="ctUpdateBarFill"></i></div>' +
      '<button class="ctup-now" id="ctUpdateNow"><i class="fas fa-cloud-arrow-down"></i> Update Now</button>' +
      (forceActive ? "" : '<button class="ctup-later" id="ctUpdateLater">Later</button>') +
      '<p class="ctup-note">Your current version: ' + esc(APP_VERSION) +
      (forceActive ? "<br>This update is required. The app will work again after updating." : "") +
      "</p></div>";
    document.body.appendChild(overlay);
    requestAnimationFrame(function () { overlay.classList.add("show"); });

    if (forceActive) {
      /* App behind the popup is unusable until the user updates. */
      document.documentElement.style.overflow = "hidden";
      document.body.style.overflow = "hidden";
      trapBack();
    }
    var nowBtn = document.getElementById("ctUpdateNow");
    var bar = document.getElementById("ctUpdateBar");
    var fill = document.getElementById("ctUpdateBarFill");
    var note = overlay.querySelector(".ctup-note");
    /* Native side reports download % and state back into this popup. */
    window.__ctUpdateProgress = function (pct) {
      var n = Math.max(0, Math.min(100, Number(pct) || 0));
      if (bar) bar.style.display = "block";
      if (fill) fill.style.width = n + "%";
      nowBtn.innerHTML = '<i class="fas fa-cloud-arrow-down"></i> Downloading... ' + n + "%";
    };
    window.__ctUpdateState = function (state) {
      if (state === "complete") {
        if (fill) fill.style.width = "100%";
        nowBtn.disabled = false;
        nowBtn.innerHTML = '<i class="fas fa-circle-check"></i> Download Complete';
        if (note) note.innerHTML =
          "Download complete. Tap <b>Install</b> on the installer screen, " +
          "or tap the download notification to install.";
      } else if (state === "error") {
        nowBtn.disabled = false;
        nowBtn.innerHTML = '<i class="fas fa-rotate-right"></i> Try Again';
        if (note) note.textContent = "Download failed. Check your internet and try again.";
      }
    };
    nowBtn.onclick = function () {
      /* Download directly inside the app -- never open a GitHub page. */
      try {
        if (window.AndroidDownload && window.AndroidDownload.downloadApk) {
          nowBtn.disabled = true;
          nowBtn.innerHTML = '<i class="fas fa-cloud-arrow-down"></i> Downloading...';
          if (bar) bar.style.display = "block";
          if (note) note.textContent =
            "Downloading the update inside the app. Please wait...";
          window.AndroidDownload.downloadApk(apkUrl);
          return;
        }
        if (window.AndroidDownload && window.AndroidDownload.download) {
          nowBtn.disabled = true;
          nowBtn.innerHTML = '<i class="fas fa-cloud-arrow-down"></i> Downloading...';
          if (note) note.textContent =
            "Downloading the update. Tap the download notification to install.";
          window.AndroidDownload.download(apkUrl, "CyberTools.apk");
          return;
        }
      } catch (e) {}
      /* Fallback (no native bridge): the direct APK file link itself,
         still no GitHub page. */
      window.location.href = apkUrl;
    };
    var later = document.getElementById("ctUpdateLater");
    if (later) later.onclick = function () {
      laterCode = code;
      shownCode = 0;
      overlay.remove();
    };
    notifyOnce(code, version, message);
  }

  function checkUpdate(manual) {
    if (checking) return Promise.resolve("checking");
    checking = true;
    return fetch(DB_URL + "settings/appUpdate.json?ts=" + Date.now(), { cache: "no-store" })
      .then(function (r) { return r.ok ? r.json() : null; })
      .then(function (upd) {
        checking = false;
        if (!upd) return manual ? "uptodate" : "none";
        var code = Number(upd.latestCode) || 0;
        try { console.log("[CyberTools update] installed=" + APP_VERSION_CODE + " admin=" + code + " force=" + (upd.force === true)); } catch (e) {}
        if (code <= APP_VERSION_CODE) {
          ssSet("ct_update_ok_code", code);
          return "uptodate";
        }
        /* Same session already verified equal/newer: a stale cached
           script returning from Admin must not re-show the popup. */
        if (!manual && Number(ssGet("ct_update_ok_code")) >= code) return "uptodate";
        if (!manual && upd.force !== true && laterCode === code) return "later";
        showPopup(upd);
        return "update";
      })
      .catch(function () { checking = false; return "offline"; /* offline: app keeps working */ });
  }
  /* Settings page "Check for Update" button: manual check always shows
     the popup when a newer version exists, even if Later was tapped. */
  window.ctCheckUpdate = function () { return checkUpdate(true); };

  // Consistent on every app open / home arrival: check now, again
  // shortly after load (network may not be ready at first paint),
  // on pageshow (back/forward restore, e.g. Admin -> Back to Home),
  // on focus and when the app becomes visible again. "Later" is
  // in-memory only, so reopening the app shows it again; a forced
  // update is never suppressed. If installed code >= Admin code,
  // checkUpdate returns "uptodate" and no popup appears anywhere.
  checkUpdate();
  setTimeout(checkUpdate, 2500);
  window.addEventListener("pageshow", function () { checkUpdate(); });
})();
