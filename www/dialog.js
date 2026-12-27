/* Cyber Tools custom dialog — replaces the black native alert box.
   Dark card, white text, green OK button. ctAlert/ctConfirm/ctPrompt
   return Promises; window.alert is routed here as a safety net.
   window.confirm/prompt are NOT overridden (they must block), so code
   uses ctConfirm/ctPrompt instead. */
(function () {
  if (window.__ctDialog) return;
  window.__ctDialog = true;
  var queue = [], open = false;

  function ensureStyle() {
    if (document.getElementById("ct-dlg-style")) return;
    var st = document.createElement("style");
    st.id = "ct-dlg-style";
    st.textContent =
      ".ct-dlg-ov{position:fixed;inset:0;background:rgba(0,0,0,.78);z-index:2147483647;display:flex;align-items:center;justify-content:center;padding:20px;box-sizing:border-box;font-family:system-ui,-apple-system,'Segoe UI',Roboto,sans-serif}" +
      ".ct-dlg-card{background:#141414;border:1px solid #00ff41;border-radius:18px;box-shadow:0 0 28px rgba(0,255,65,.35);width:100%;max-width:360px;padding:22px 20px;box-sizing:border-box;color:#fff}" +
      ".ct-dlg-msg{color:#fff;font-size:1rem;line-height:1.55;white-space:pre-wrap;word-break:break-word;margin:0 0 18px}" +
      ".ct-dlg-in{width:100%;box-sizing:border-box;background:#000;border:1px solid #00ff41;border-radius:10px;color:#fff;font-size:1rem;padding:11px 12px;outline:none;margin:0 0 18px;caret-color:#00ff41}" +
      ".ct-dlg-btns{display:flex;gap:10px;justify-content:flex-end}" +
      ".ct-dlg-btn{border:none;border-radius:12px;padding:12px 26px;font-size:.95rem;font-weight:700;cursor:pointer}" +
      ".ct-dlg-ok{background:#00ff41;color:#000}" +
      ".ct-dlg-cancel{background:#2a2a2a;color:#fff;border:1px solid #444}";
    (document.head || document.documentElement).appendChild(st);
  }

  function show(job) {
    open = true;
    ensureStyle();
    var ov = document.createElement("div");
    ov.className = "ct-dlg-ov";
    var card = document.createElement("div");
    card.className = "ct-dlg-card";
    var msg = document.createElement("p");
    msg.className = "ct-dlg-msg";
    msg.textContent = job.message == null ? "" : String(job.message);
    card.appendChild(msg);
    var input = null;
    if (job.type === "prompt") {
      input = document.createElement("input");
      input.className = "ct-dlg-in";
      input.type = "text";
      input.value = job.def == null ? "" : String(job.def);
      card.appendChild(input);
    }
    var btns = document.createElement("div");
    btns.className = "ct-dlg-btns";
    function finish(val) {
      ov.remove();
      open = false;
      job.resolve(val);
      if (queue.length) show(queue.shift());
    }
    if (job.type !== "alert") {
      var cancel = document.createElement("button");
      cancel.className = "ct-dlg-btn ct-dlg-cancel";
      cancel.textContent = "Cancel";
      cancel.onclick = function () { finish(job.type === "prompt" ? null : false); };
      btns.appendChild(cancel);
    }
    var ok = document.createElement("button");
    ok.className = "ct-dlg-btn ct-dlg-ok";
    ok.textContent = "OK";
    ok.onclick = function () {
      finish(job.type === "prompt" ? input.value : true);
    };
    btns.appendChild(ok);
    card.appendChild(btns);
    ov.appendChild(card);
    document.body.appendChild(ov);
    ov.addEventListener("keydown", function (e) {
      if (e.key === "Enter") ok.click();
      if (e.key === "Escape" && job.type !== "alert") finish(job.type === "prompt" ? null : false);
    });
    setTimeout(function () { (input || ok).focus(); if (input) input.select(); }, 30);
  }

  function enqueue(type, message, def) {
    return new Promise(function (resolve) {
      var job = { type: type, message: message, def: def, resolve: resolve };
      function start() { if (open) queue.push(job); else show(job); }
      if (document.body) start();
      else document.addEventListener("DOMContentLoaded", start);
    });
  }

  window.ctAlert = function (message) { return enqueue("alert", message); };
  window.ctConfirm = function (message) { return enqueue("confirm", message); };
  window.ctPrompt = function (message, def) { return enqueue("prompt", message, def); };
  /* Safety net: any leftover/native alert in any tool page shows the
     readable custom dialog instead of the black native box. */
  window.alert = function (message) { return window.ctAlert(message); };
})();
