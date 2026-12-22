/* =========================================================
   Sugar Life Android Bridge
   - Connects WebView UI to native Android Keystore, WorkManager
     battery reporter, edge-to-edge theme sync, pull-to-refresh,
     and configurable live data source URL.
   ========================================================= */

(() => {
  "use strict";

  const bridge = window.SugarAndroid || null;
  if (!bridge) return;

  const LIVE_SESSION_KEY = "sugar-dashboard:live-passphrase";

  function safeJsonParse(raw, fallback) {
    try {
      return raw ? JSON.parse(raw) : fallback;
    } catch (error) {
      return fallback;
    }
  }

  function getConfig() {
    return safeJsonParse(bridge.getConfigJson(), {});
  }

  function getAppInfo() {
    return safeJsonParse(bridge.getAppInfoJson(), {});
  }

  function getBatteryInfo() {
    return safeJsonParse(bridge.getBatteryInfoJson(), {
      level: -1,
      state: "unknown",
      stateLabel: "读取中",
      model: "Android",
    });
  }

  function deriveRepoFromUrl(url) {
    try {
      const parsed = new URL(url);
      if (parsed.hostname.endsWith(".github.io")) {
        const owner = parsed.hostname.slice(0, -".github.io".length);
        const repo = parsed.pathname.split("/").filter(Boolean)[0];
        if (owner && repo) return `${owner}/${repo}`;
      }
    } catch (error) {
      // ignore
    }
    return "";
  }

  /* ---------------------------------------------------------
     1. Pre-boot initialization (runs before js/app.js)
     --------------------------------------------------------- */

  // Seed fallback sync repo from configured live URL
  const initialConfig = getConfig();
  if (window.SUGAR && typeof window.SUGAR === "object") {
    const derivedRepo =
      initialConfig.batteryRepo || deriveRepoFromUrl(initialConfig.liveDataUrl);
    if (derivedRepo) {
      window.SUGAR.sync = { ...(window.SUGAR.sync || {}), repo: derivedRepo };
    }
  }

  // Pre-populate sessionStorage from Android Keystore if remembered
  try {
    const savedPass = bridge.getSavedPassphrase();
    if (savedPass && !sessionStorage.getItem(LIVE_SESSION_KEY)) {
      sessionStorage.setItem(LIVE_SESSION_KEY, savedPass);
    }
  } catch (error) {
    // ignore
  }

  /* ---------------------------------------------------------
     2. Hooks invoked by bundled js/app.js
     --------------------------------------------------------- */

  let rememberChecked = initialConfig.rememberPassphrase !== false;
  let appModalOpen = false;

  window.__sugarAndroidHooks = {
    onPassphraseUnlocked(passphrase) {
      try {
        const checkbox = document.getElementById("androidRememberPass");
        const shouldRemember = checkbox ? Boolean(checkbox.checked) : rememberChecked;
        rememberChecked = shouldRemember;
        bridge.setRememberPassphrase(shouldRemember);
        if (shouldRemember && passphrase) {
          bridge.savePassphrase(passphrase);
        } else {
          bridge.clearSavedPassphrase();
        }
      } catch (error) {
        // ignore
      }
      refreshAndroidUiState();
    },

    onSavedPassphraseInvalid() {
      try {
        bridge.clearSavedPassphrase();
      } catch (error) {
        // ignore
      }
    },

    onLivePayload(info) {
      if (!info) return;
      try {
        bridge.onLiveUnlocked(String(info.repo || ""), String(info.syncToken || ""));
      } catch (error) {
        // ignore
      }
      refreshAndroidUiState();
    },
  };

  /* ---------------------------------------------------------
     3. Native -> Web callbacks
     --------------------------------------------------------- */

  window.__sugarApplyInsets = (topDp, bottomDp) => {
    const root = document.documentElement;
    root.style.setProperty("--android-inset-top", `${Math.max(0, Number(topDp) || 0)}px`);
    root.style.setProperty(
      "--android-inset-bottom",
      `${Math.max(0, Number(bottomDp) || 0)}px`
    );
  };

  window.__sugarAndroidRefresh = async () => {
    const api = window.__sugarAndroidApi;
    if (!api || typeof api.refreshLiveData !== "function") {
      bridge.onRefreshComplete("");
      return;
    }

    try {
      const result = await api.refreshLiveData();
      if (result?.status === "updated") {
        api.showToast?.("实时数据已刷新");
      } else if (result?.status === "unchanged") {
        api.showToast?.("已是最新数据");
      } else if (result?.status === "locked") {
        api.showToast?.("请输入口令解锁实时数据");
      } else if (result?.status === "demo") {
        api.showToast?.("当前为演示数据模式");
      } else if (result?.status === "error") {
        api.showToast?.("刷新失败，请检查网络或数据源地址");
      }
    } catch (error) {
      api.showToast?.("刷新失败，请稍后重试");
    } finally {
      bridge.onRefreshComplete("");
      refreshAndroidUiState();
    }
  };

  window.__sugarAndroidHandleBack = () => {
    if (appModalOpen) {
      closeAppModal();
      return true;
    }

    const api = window.__sugarAndroidApi;
    if (!api) return false;

    if (api.isDrawerOpen && api.isDrawerOpen()) {
      api.closeDrawer?.();
      return true;
    }

    if (api.isLiveGateOpen && api.isLiveGateOpen()) {
      api.skipLiveData?.();
      return true;
    }

    return false;
  };

  window.__sugarOnBatteryReportResult = (jsonStr) => {
    const result = safeJsonParse(jsonStr, { ok: false, message: "上报失败" });
    updateBatteryStatusText(result.message || (result.ok ? "上报成功" : "上报失败"), result.ok);
    const buttons = document.querySelectorAll("[data-android-battery-now]");
    buttons.forEach((btn) => {
      btn.disabled = false;
      btn.textContent = "立即上报电量";
    });
    if (result.ok) {
      window.__sugarAndroidApi?.showToast?.("本机电量已上报，Actions 将在数十秒内更新");
    } else {
      window.__sugarAndroidApi?.showToast?.(result.message || "电量上报失败");
    }
  };

  window.__sugarOnResume = () => {
    refreshAndroidUiState();
  };

  /* ---------------------------------------------------------
     4. Theme & Overlay Observers -> Native Sync
     --------------------------------------------------------- */

  function syncThemeToNative() {
    const theme = document.documentElement.dataset.theme === "light" ? "light" : "dark";
    try {
      bridge.onThemeChanged(theme);
    } catch (error) {
      // ignore
    }
  }

  function syncSwipeRefreshState() {
    const overlayActive =
      appModalOpen ||
      document.body.classList.contains("drawer-open") ||
      document.body.classList.contains("live-locked");
    try {
      bridge.setSwipeRefreshEnabled(!overlayActive);
    } catch (error) {
      // ignore
    }
  }

  function startObservers() {
    syncThemeToNative();
    syncSwipeRefreshState();

    const themeObserver = new MutationObserver(() => {
      syncThemeToNative();
    });
    themeObserver.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ["data-theme"],
    });

    const bodyObserver = new MutationObserver(() => {
      syncSwipeRefreshState();
      refreshAndroidUiState();
    });
    bodyObserver.observe(document.body, {
      attributes: true,
      attributeFilter: ["class"],
    });
  }

  /* ---------------------------------------------------------
     5. UI Enhancements: Live Gate, Settings Drawer, App Modal
     --------------------------------------------------------- */

  function escapeHtml(value) {
    return String(value ?? "").replace(/[&<>"']/g, (ch) => {
      return (
        { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[ch] ||
        ch
      );
    });
  }

  function enhanceLiveGate() {
    const form = document.getElementById("liveGateForm");
    const foot = document.querySelector(".live-gate-foot");
    if (!form || !foot) return;

    const footSpan = foot.querySelector("span");
    if (footSpan) {
      footSpan.textContent = "口令使用 Android Keystore 加密保存，仅存于本机。";
    }

    if (!document.getElementById("androidGateOptions")) {
      const cfg = getConfig();
      rememberChecked = cfg.rememberPassphrase !== false;
      const box = document.createElement("div");
      box.className = "android-gate-options";
      box.id = "androidGateOptions";
      box.innerHTML = `
        <label class="android-check">
          <input type="checkbox" id="androidRememberPass" ${rememberChecked ? "checked" : ""}>
          <span>记住口令（本机加密保存）</span>
        </label>
        <button type="button" class="android-gate-link" id="androidGateConfigBtn">数据源设置</button>
      `;
      form.insertAdjacentElement("afterend", box);

      const cb = document.getElementById("androidRememberPass");
      cb?.addEventListener("change", () => {
        rememberChecked = Boolean(cb.checked);
        bridge.setRememberPassphrase(rememberChecked);
      });

      document
        .getElementById("androidGateConfigBtn")
        ?.addEventListener("click", () => {
          openAppModal();
        });
    }
  }

  function buildAndroidControlsHtml(prefix, cfg, battery, appInfo) {
    const tokenHint = cfg.hasCustomToken
      ? "当前使用自定义电量上报 Token（已加密存储）"
      : cfg.hasSyncToken
        ? "已自动复用解锁后的同步 Token（Actions: write）"
        : "未检测到同步 Token：请先解锁实时数据，或在下方填入 fine-grained PAT";

    const batteryLabel =
      battery.level >= 0
        ? `${battery.level}% · ${battery.stateLabel}`
        : "暂无法读取电量";

    return `
      <div class="android-section" data-android-panel="${prefix}">
        <div class="android-section-head">
          <h3>Android 客户端</h3>
          <span class="android-badge">v${escapeHtml(appInfo.versionName || "1.0.0")}</span>
        </div>

        <div class="field">
          <label for="${prefix}LiveUrl">加密实时数据源地址</label>
          <input class="input" id="${prefix}LiveUrl" type="url" inputmode="url" autocomplete="off"
            value="${escapeHtml(cfg.liveDataUrl || "")}"
            placeholder="https://uid000000001.github.io/sugar-dashboard/assets/live.enc.json">
          <div class="android-btn-row">
            <button type="button" class="android-btn android-btn--accent" data-android-save-url="${prefix}">保存并刷新</button>
            <button type="button" class="android-btn" data-android-reset-url="${prefix}">恢复默认</button>
          </div>
        </div>

        <div class="android-divider"></div>

        <div class="android-battery-pill">
          <span>本机电量（${escapeHtml(battery.model || "Android")}）</span>
          <strong data-android-battery-readout>${escapeHtml(batteryLabel)}</strong>
        </div>

        <div class="switch-row">
          <div class="switch-copy">
            <label for="${prefix}BatteryEnabled">自动上报本机电量</label>
            <small>每 30 分钟后台自动通过 GitHub dispatch 同步到仪表盘（替代 Tasker）</small>
          </div>
          <label class="switch">
            <input type="checkbox" id="${prefix}BatteryEnabled" ${cfg.batteryEnabled ? "checked" : ""}>
            <span class="switch-track" aria-hidden="true"><span class="switch-thumb"></span></span>
            <span class="sr-only">自动上报本机电量</span>
          </label>
        </div>

        <div class="field">
          <label for="${prefix}DeviceId">设备 ID（仅小写字母、数字和连字符）</label>
          <input class="input" id="${prefix}DeviceId" type="text" maxlength="40" autocomplete="off"
            value="${escapeHtml(cfg.batteryDeviceId || "")}" placeholder="android-phone">
        </div>

        <div class="field">
          <label for="${prefix}DeviceName">设备显示名称</label>
          <input class="input" id="${prefix}DeviceName" type="text" maxlength="40" autocomplete="off"
            value="${escapeHtml(cfg.batteryDeviceName || "")}" placeholder="Android Phone">
        </div>

        <div class="field">
          <span class="field-label">设备图标</span>
          <div class="segmented" role="radiogroup" aria-label="设备图标">
            <label class="segment">
              <input type="radio" name="${prefix}DeviceIcon" value="phone" ${cfg.batteryIcon === "phone" || !cfg.batteryIcon ? "checked" : ""}>
              <span>手机</span>
            </label>
            <label class="segment">
              <input type="radio" name="${prefix}DeviceIcon" value="tablet" ${cfg.batteryIcon === "tablet" ? "checked" : ""}>
              <span>平板</span>
            </label>
            <label class="segment">
              <input type="radio" name="${prefix}DeviceIcon" value="watch" ${cfg.batteryIcon === "watch" ? "checked" : ""}>
              <span>手表</span>
            </label>
          </div>
        </div>

        <div class="field">
          <label for="${prefix}BatteryToken">独立上报 Token（可选）</label>
          <input class="input" id="${prefix}BatteryToken" type="password" autocomplete="off"
            placeholder="${cfg.hasCustomToken ? "已保存自定义 Token（留空保持不变）" : "留空则自动复用同步 Token"}">
          <p class="field-hint" data-android-token-hint>${escapeHtml(tokenHint)}</p>
        </div>

        <div class="android-btn-row">
          <button type="button" class="android-btn android-btn--accent" data-android-save-battery="${prefix}">保存电量设置</button>
          <button type="button" class="android-btn" data-android-battery-now="${prefix}">立即上报电量</button>
        </div>
        <p class="android-status-line" data-android-battery-status>${escapeHtml(cfg.lastBatteryReportMsg || "")}</p>

        <div class="android-divider"></div>

        <div class="switch-row">
          <div class="switch-copy">
            <label for="${prefix}RememberPass">本机记住解锁口令</label>
            <small>使用 Android Keystore 加密存储，下次打开自动解锁</small>
          </div>
          <label class="switch">
            <input type="checkbox" id="${prefix}RememberPass" ${cfg.rememberPassphrase !== false ? "checked" : ""}>
            <span class="switch-track" aria-hidden="true"><span class="switch-thumb"></span></span>
            <span class="sr-only">本机记住解锁口令</span>
          </label>
        </div>

        <div class="android-btn-row">
          <button type="button" class="android-btn android-btn--danger" data-android-lock-now>锁定并清除口令</button>
          <button type="button" class="android-btn" data-android-clear-cache>清除离线缓存</button>
        </div>
      </div>
    `;
  }

  function bindAndroidPanelEvents(rootEl, prefix) {
    if (!rootEl) return;

    // Prevent drawer's form auto-save from firing on Android-only inputs
    rootEl.querySelectorAll("input, select").forEach((el) => {
      el.addEventListener("input", (event) => event.stopPropagation());
      el.addEventListener("change", (event) => event.stopPropagation());
    });

    const urlInput = rootEl.querySelector(`#${prefix}LiveUrl`);
    rootEl
      .querySelector(`[data-android-save-url="${prefix}"]`)
      ?.addEventListener("click", async () => {
        const value = String(urlInput?.value || "").trim();
        if (!bridge.setLiveDataUrl(value)) {
          window.__sugarAndroidApi?.showToast?.("请输入有效的 http(s) 数据源地址");
          return;
        }
        window.__sugarAndroidApi?.showToast?.("数据源已保存，正在刷新…");
        if (appModalOpen) closeAppModal();
        await window.__sugarAndroidRefresh();
      });

    rootEl
      .querySelector(`[data-android-reset-url="${prefix}"]`)
      ?.addEventListener("click", async () => {
        const defaultUrl = bridge.resetLiveDataUrl();
        if (urlInput) urlInput.value = defaultUrl;
        window.__sugarAndroidApi?.showToast?.("已恢复默认数据源地址");
        await window.__sugarAndroidRefresh();
      });

    const saveBattery = () => {
      const enabled = Boolean(rootEl.querySelector(`#${prefix}BatteryEnabled`)?.checked);
      const rawId = String(rootEl.querySelector(`#${prefix}DeviceId`)?.value || "")
        .trim()
        .toLowerCase()
        .replace(/[^a-z0-9-]+/g, "-")
        .replace(/^-+|-+$/g, "")
        .slice(0, 40);
      const deviceId = rawId || "android-phone";
      const idInput = rootEl.querySelector(`#${prefix}DeviceId`);
      if (idInput) idInput.value = deviceId;

      const deviceName =
        String(rootEl.querySelector(`#${prefix}DeviceName`)?.value || "").trim().slice(0, 40) ||
        "Android Phone";
      const iconRadio = rootEl.querySelector(`input[name="${prefix}DeviceIcon"]:checked`);
      const icon = iconRadio ? iconRadio.value : "phone";
      const tokenInput = rootEl.querySelector(`#${prefix}BatteryToken`);
      const customToken = String(tokenInput?.value || "").trim();

      bridge.saveBatteryConfig(enabled, deviceId, deviceName, icon, customToken, false);
      if (tokenInput && customToken) {
        tokenInput.value = "";
        tokenInput.placeholder = "已保存自定义 Token（留空保持不变）";
      }
      refreshAndroidUiState();
      return true;
    };

    rootEl
      .querySelector(`[data-android-save-battery="${prefix}"]`)
      ?.addEventListener("click", () => {
        saveBattery();
        window.__sugarAndroidApi?.showToast?.("本机电量上报设置已保存");
      });

    rootEl.querySelector(`#${prefix}BatteryEnabled`)?.addEventListener("change", () => {
      saveBattery();
      const enabled = Boolean(rootEl.querySelector(`#${prefix}BatteryEnabled`)?.checked);
      window.__sugarAndroidApi?.showToast?.(
        enabled ? "已开启后台定时电量上报" : "已关闭后台定时电量上报"
      );
    });

    rootEl
      .querySelector(`[data-android-battery-now="${prefix}"]`)
      ?.addEventListener("click", (event) => {
        saveBattery();
        const btn = event.currentTarget;
        btn.disabled = true;
        btn.textContent = "正在上报…";
        updateBatteryStatusText("正在向 GitHub 发送本机电量…", null);
        bridge.reportBatteryNow();
      });

    rootEl.querySelector(`#${prefix}RememberPass`)?.addEventListener("change", (event) => {
      const checked = Boolean(event.target.checked);
      rememberChecked = checked;
      bridge.setRememberPassphrase(checked);
      if (!checked) {
        bridge.clearSavedPassphrase();
        window.__sugarAndroidApi?.showToast?.("已关闭记住口令并清除本机凭据");
      } else {
        const current = sessionStorage.getItem(LIVE_SESSION_KEY);
        if (current) bridge.savePassphrase(current);
        window.__sugarAndroidApi?.showToast?.("已开启本机加密记住口令");
      }
      refreshAndroidUiState();
    });

    rootEl.querySelector("[data-android-lock-now]")?.addEventListener("click", () => {
      bridge.clearSavedPassphrase();
      try {
        sessionStorage.removeItem(LIVE_SESSION_KEY);
      } catch (error) {
        // ignore
      }
      if (appModalOpen) closeAppModal();
      window.__sugarAndroidApi?.closeDrawer?.();
      window.location.reload();
    });

    rootEl.querySelector("[data-android-clear-cache]")?.addEventListener("click", () => {
      bridge.clearLiveCache();
      window.__sugarAndroidApi?.showToast?.("已清除离线缓存");
    });
  }

  function updateBatteryStatusText(message, isOk) {
    document.querySelectorAll("[data-android-battery-status]").forEach((el) => {
      el.textContent = message || "";
      el.classList.toggle("is-ok", isOk === true);
      el.classList.toggle("is-err", isOk === false);
    });
  }

  function injectDrawerAndroidSection() {
    const drawerBody = document.querySelector("#settingsDrawer .drawer-body");
    if (!drawerBody || drawerBody.querySelector('[data-android-panel="drawer"]')) return;

    const note = drawerBody.querySelector(".form-note");
    const wrapper = document.createElement("div");
    wrapper.innerHTML = buildAndroidControlsHtml(
      "drawer",
      getConfig(),
      getBatteryInfo(),
      getAppInfo()
    );
    const panel = wrapper.firstElementChild;
    if (note) {
      note.insertAdjacentElement("beforebegin", panel);
    } else {
      drawerBody.appendChild(panel);
    }
    bindAndroidPanelEvents(panel, "drawer");
  }

  function injectFooterAppButton() {
    const footLinks = document.querySelector(".foot-links");
    if (!footLinks || document.getElementById("androidAppBtn")) return;

    const btn = document.createElement("button");
    btn.className = "foot-link foot-link--button";
    btn.id = "androidAppBtn";
    btn.type = "button";
    btn.innerHTML = `
      <svg class="foot-icon" aria-hidden="true"><use href="#i-phone"></use></svg>
      <span><b>客户端</b>数据源 / 电量</span>
    `;
    btn.addEventListener("click", openAppModal);
    footLinks.appendChild(btn);

    // Tapping DEMO/LOCKED badge reopens live unlock gate
    const dataTag = document.getElementById("dataModeTag");
    if (dataTag) {
      dataTag.classList.add("is-clickable");
      dataTag.addEventListener("click", () => {
        const mode = window.__sugarAndroidApi?.getMode?.();
        if (mode !== "live") {
          window.__sugarAndroidApi?.openLiveGate?.();
        } else {
          openAppModal();
        }
      });
    }

    const servicePill = document.getElementById("servicePill");
    if (servicePill) {
      servicePill.classList.add("is-clickable");
      servicePill.addEventListener("click", () => {
        const mode = window.__sugarAndroidApi?.getMode?.();
        if (mode !== "live") {
          window.__sugarAndroidApi?.openLiveGate?.();
        } else {
          window.__sugarAndroidRefresh();
        }
      });
    }
  }

  function ensureAppModal() {
    let modal = document.getElementById("androidAppModal");
    if (modal) return modal;

    modal = document.createElement("div");
    modal.className = "android-modal";
    modal.id = "androidAppModal";
    modal.hidden = true;
    modal.innerHTML = `
      <div class="android-modal-card" role="dialog" aria-modal="true" aria-labelledby="androidModalTitle">
        <header class="android-modal-head">
          <div>
            <p class="eyebrow">Android App</p>
            <h2 id="androidModalTitle">客户端配置</h2>
          </div>
          <button type="button" class="icon-btn icon-btn--sm" id="androidModalClose" aria-label="关闭">
            <svg class="icon" aria-hidden="true"><use href="#i-close"></use></svg>
          </button>
        </header>
        <div class="android-modal-body" id="androidModalBody"></div>
        <div class="android-modal-foot">
          <button type="button" class="android-btn android-btn--accent" id="androidModalUnlock">解锁实时数据</button>
          <button type="button" class="android-btn" id="androidModalDone">关闭</button>
        </div>
      </div>
    `;
    document.body.appendChild(modal);

    modal.addEventListener("click", (event) => {
      if (event.target === modal) closeAppModal();
    });
    modal.querySelector("#androidModalClose")?.addEventListener("click", closeAppModal);
    modal.querySelector("#androidModalDone")?.addEventListener("click", closeAppModal);
    modal.querySelector("#androidModalUnlock")?.addEventListener("click", () => {
      closeAppModal();
      window.__sugarAndroidApi?.openLiveGate?.();
    });

    return modal;
  }

  function openAppModal() {
    const modal = ensureAppModal();
    const body = modal.querySelector("#androidModalBody");
    const cfg = getConfig();
    const battery = getBatteryInfo();
    const appInfo = getAppInfo();
    if (body) {
      body.innerHTML = buildAndroidControlsHtml("modal", cfg, battery, appInfo);
      bindAndroidPanelEvents(body.firstElementChild, "modal");
    }

    const unlockBtn = modal.querySelector("#androidModalUnlock");
    if (unlockBtn) {
      unlockBtn.hidden = window.__sugarAndroidApi?.getMode?.() === "live";
    }

    modal.hidden = false;
    appModalOpen = true;
    syncSwipeRefreshState();
  }

  function closeAppModal() {
    const modal = document.getElementById("androidAppModal");
    if (modal) modal.hidden = true;
    appModalOpen = false;
    syncSwipeRefreshState();
  }

  function refreshAndroidUiState() {
    const cfg = getConfig();
    const battery = getBatteryInfo();

    const batteryLabel =
      battery.level >= 0
        ? `${battery.level}% · ${battery.stateLabel}`
        : "暂无法读取电量";
    document.querySelectorAll("[data-android-battery-readout]").forEach((el) => {
      el.textContent = batteryLabel;
    });

    const tokenHint = cfg.hasCustomToken
      ? "当前使用自定义电量上报 Token（已加密存储）"
      : cfg.hasSyncToken
        ? "已自动复用解锁后的同步 Token（Actions: write）"
        : "未检测到同步 Token：请先解锁实时数据，或在下方填入 fine-grained PAT";
    document.querySelectorAll("[data-android-token-hint]").forEach((el) => {
      el.textContent = tokenHint;
    });

    ["drawer", "modal"].forEach((prefix) => {
      const enabledEl = document.getElementById(`${prefix}BatteryEnabled`);
      if (enabledEl) enabledEl.checked = Boolean(cfg.batteryEnabled);
      const rememberEl = document.getElementById(`${prefix}RememberPass`);
      if (rememberEl) rememberEl.checked = cfg.rememberPassphrase !== false;
      const urlEl = document.getElementById(`${prefix}LiveUrl`);
      if (urlEl && document.activeElement !== urlEl && cfg.liveDataUrl) {
        urlEl.value = cfg.liveDataUrl;
      }
    });

    if (cfg.lastBatteryReportMsg) {
      updateBatteryStatusText(cfg.lastBatteryReportMsg, null);
    }
  }

  function bindExternalLinks() {
    document.addEventListener("click", (event) => {
      const link = event.target?.closest?.('a[target="_blank"][href]');
      if (!link) return;
      const href = link.getAttribute("href") || "";
      if (/^https?:\/\//i.test(href)) {
        event.preventDefault();
        bridge.openExternalUrl(href);
      }
    });
  }

  function onReady() {
    startObservers();
    bindExternalLinks();
    enhanceLiveGate();
    injectDrawerAndroidSection();
    injectFooterAppButton();
    refreshAndroidUiState();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", onReady);
  } else {
    onReady();
  }
})();
