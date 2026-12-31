/* Cyber Tools VIP helper: legacy keys + VIP user accounts (username+key, device-bound). */
(function () {
  function clearVip() {
    try {
      localStorage.removeItem("vip_status");
      localStorage.removeItem("vip_expiry");
      localStorage.removeItem("vip_user");
      localStorage.removeItem("vip_account");
      localStorage.removeItem("ct_vip_own");
    } catch (e) {}
  }
  function checkExpiry() {
    try {
      if (localStorage.getItem("vip_status") === "active") {
        var exp = localStorage.getItem("vip_expiry");
        if (exp && Date.now() > new Date(exp).getTime()) { clearVip(); return false; }
        return true;
      }
    } catch (e) {}
    return false;
  }
  checkExpiry();
  window.vipIsActive = checkExpiry;
  window.vipLogout = function () { clearVip(); }; /* deviceId kept on purpose */

  /* Own username+key saved on this phone only, so the user can see/copy
     them in Settings. Cleared on logout/expiry/lock via clearVip(). */
  window.vipSaveOwn = function (username, key) {
    try {
      if (!key) return;
      localStorage.setItem("ct_vip_own", JSON.stringify({
        username: String(username || ""), key: String(key).trim().toUpperCase()
      }));
    } catch (e) {}
  };
  window.vipOwn = function () {
    try {
      var o = JSON.parse(localStorage.getItem("ct_vip_own") || "null");
      return (o && o.key) ? o : null;
    } catch (e) { return null; }
  };

  window.sha256Hex = function (text) {
    var enc = new TextEncoder().encode(text);
    return crypto.subtle.digest("SHA-256", enc).then(function (buf) {
      return Array.from(new Uint8Array(buf)).map(function (b) {
        return b.toString(16).padStart(2, "0");
      }).join("");
    });
  };

  window.vipUsernameKey = function (username) {
    return String(username || "").trim().toLowerCase().replace(/[^a-z0-9_-]/g, "_");
  };
  window.vipDeviceId = function () {
    try {
      var id = localStorage.getItem("vip_device_id");
      if (!id) {
        id = "dev-" + (crypto.randomUUID ? crypto.randomUUID() :
          Date.now().toString(36) + "-" + Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2));
        localStorage.setItem("vip_device_id", id);
      }
      return id;
    } catch (e) { return "dev-unknown"; }
  };
  window.vipDeviceModel = function () {
    try {
      var ua = navigator.userAgent || "";
      var m = ua.match(/Android [^;]+; ([^;)]+)/);
      if (m) return m[1].trim();
      return (navigator.platform || "Unknown device") + " / " + ua.slice(0, 60);
    } catch (e) { return "Unknown device"; }
  };

  function getDb(db) {
    if (db) return db;
    try {
      if (typeof firebase !== "undefined") {
        if (!firebase.apps.length && typeof FIREBASE_CONFIG !== "undefined") firebase.initializeApp(FIREBASE_CONFIG);
        return firebase.database();
      }
    } catch (e) {}
    return null;
  }
  window.vipDb = getDb;

  function celebrateUnlock(expiry) {
    if (window.ctNotifyLocal) {
      window.ctNotifyLocal("vip", "VIP Unlocked",
        "Congratulations! VIP is active until " + new Date(expiry).toLocaleDateString() +
        ". All VIP tools are now unlocked.", true);
    }
  }
  function setUnlocked(username, expiry, celebrate, key) {
    localStorage.setItem("vip_status", "active");
    localStorage.setItem("vip_expiry", new Date(expiry).toISOString());
    localStorage.setItem("vip_user", username);
    localStorage.setItem("vip_account", "1");
    localStorage.setItem("vip_last_check", String(Date.now()));
    if (key) window.vipSaveOwn(username, key);
    if (celebrate) celebrateUnlock(expiry);
  }

  /* Username + key login. First login binds this device; same device can
     logout/login again; another device is blocked. */
  window.vipLogin = function (db, username, keyInput) {
    db = getDb(db);
    if (!db) return Promise.resolve({ ok: false, error: "Login failed. Check internet and try again." });
    var ukey = window.vipUsernameKey(username);
    var key = String(keyInput || "").trim().toUpperCase();
    if (!ukey || !key) return Promise.resolve({ ok: false, error: "Please enter VIP username and key." });
    return window.sha256Hex(key).then(function (hash) {
      var ref = db.ref("vip_accounts/" + ukey);
      return ref.once("value").then(function (snap) {
        var rec = snap.val();
        if (!rec) return { ok: false, accountMissing: true, error: "VIP username not found." };
        if (rec.keyHash !== hash) return { ok: false, error: "Wrong VIP key." };
        if (rec.status === "deleted") return { ok: false, error: "This VIP ID has been deleted. Contact admin." };
        if (rec.status !== "active") return { ok: false, error: "This VIP ID is locked. Contact admin." };
        if (!rec.expiry || Date.now() > rec.expiry) return { ok: false, error: "Your VIP has expired. Please renew." };
        var devId = window.vipDeviceId();
        if (rec.deviceId && rec.deviceId !== devId) {
          return { ok: false, error: "This VIP ID is locked to another device. Contact admin." };
        }
        if (!rec.deviceId) {
          var bound = {};
          for (var p in rec) bound[p] = rec[p];
          bound.deviceId = devId;
          bound.deviceModel = window.vipDeviceModel();
          bound.lastLoginAt = Date.now();
          return ref.set(bound).then(function () {
            setUnlocked(rec.username || username, rec.expiry, true, key);
            return { ok: true, expiry: rec.expiry };
          }).catch(function () {
            return { ok: false, error: "Login failed. Check internet and try again." };
          });
        }
        setUnlocked(rec.username || username, rec.expiry, true, key);
        return { ok: true, expiry: rec.expiry };
      });
    }).catch(function () {
      return { ok: false, error: "Login failed. Check internet and try again." };
    });
  };

  /* Ongoing enforcement: deleted/locked/expired/other-device locks at once. */
  window.vipCheckAccount = function (db, force) {
    try {
      if (localStorage.getItem("vip_account") !== "1") return Promise.resolve(checkExpiry());
      var user = localStorage.getItem("vip_user");
      if (!user) return Promise.resolve(false);
      var last = Number(localStorage.getItem("vip_last_check") || 0);
      if (!force && Date.now() - last < 60000) return Promise.resolve(checkExpiry());
      db = getDb(db);
      if (!db) return Promise.resolve(checkExpiry()); /* offline: cached status */
      return db.ref("vip_accounts/" + window.vipUsernameKey(user)).once("value").then(function (snap) {
        var rec = snap.val();
        localStorage.setItem("vip_last_check", String(Date.now()));
        if (!rec || rec.status !== "active" || !rec.expiry || Date.now() > rec.expiry ||
            (rec.deviceId && rec.deviceId !== window.vipDeviceId())) {
          clearVip();
          return false;
        }
        setUnlocked(rec.username || user, rec.expiry); /* picks up admin time extension */
        return true;
      }).catch(function () { return checkExpiry(); }); /* offline: cached */
    } catch (e) { return Promise.resolve(checkExpiry()); }
  };
  setTimeout(function () { window.vipCheckAccount(null, false); }, 300);

  /* Legacy one-time keys (vip_keys) still work. */
  window.activateVipKey = function (db, keyInput, nameInput) {
    db = getDb(db);
    if (!db) return Promise.resolve({ ok: false, error: "Activation failed. Check internet and try again." });
    var key = String(keyInput || "").trim().toUpperCase();
    if (!key) return Promise.resolve({ ok: false, error: "Please enter the VIP key." });
    return window.sha256Hex(key).then(function (hash) {
      var ref = db.ref("vip_keys/" + hash);
      return ref.once("value").then(function (snap) {
        var rec = snap.val();
        if (!rec) return { ok: false, error: "Invalid Key!" };
        if (rec.used) return { ok: false, error: "This key has already been used." };
        var days = Number(rec.days) || 30;
        var now = Date.now();
        var expiry = now + days * 86400000;
        var update = {
          days: rec.days, note: rec.note || "", createdAt: rec.createdAt,
          ownerUid: rec.ownerUid, used: true,
          activatedAt: now, expiry: expiry,
          activatedBy: String(nameInput || rec.note || "")
        };
        return ref.set(update).then(function () {
          localStorage.setItem("vip_status", "active");
          localStorage.setItem("vip_expiry", new Date(expiry).toISOString());
          localStorage.removeItem("vip_account");
          if (nameInput) localStorage.setItem("vip_user", nameInput);
          window.vipSaveOwn(nameInput || rec.note || "", key);
          celebrateUnlock(expiry);
          return { ok: true, expiry: expiry, days: days };
        }).catch(function () {
          return { ok: false, error: "Activation failed. Check internet and try again." };
        });
      });
    }).catch(function () {
      return { ok: false, error: "Activation failed. Check internet and try again." };
    });
  };
})();
