/* =========================================================
   Sync upstream web dashboard into Android app assets
   ---------------------------------------------------------
   Copies index.html, css/, js/, assets/ into
   android/app/src/main/assets/www/ and applies clean,
   verified Android WebView bridge hooks without modifying
   the root web repository files.
   ========================================================= */

import { cp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ANDROID_DIR = path.dirname(fileURLToPath(import.meta.url));
const ROOT_DIR = path.resolve(ANDROID_DIR, "..");
const WWW_DIR = path.join(ANDROID_DIR, "app", "src", "main", "assets", "www");
const EXTRAS_DIR = path.join(ANDROID_DIR, "web-extras");

function replaceExact(source, search, replacement, label) {
  if (!source.includes(search)) {
    throw new Error(`sync-web.mjs: anchor not found for "${label}"`);
  }
  return source.replace(search, replacement);
}

async function main() {
  await rm(WWW_DIR, { recursive: true, force: true });
  await mkdir(WWW_DIR, { recursive: true });

  // Copy core web files
  await cp(path.join(ROOT_DIR, "assets"), path.join(WWW_DIR, "assets"), {
    recursive: true,
  });
  await cp(path.join(ROOT_DIR, "css"), path.join(WWW_DIR, "css"), {
    recursive: true,
  });
  await cp(path.join(ROOT_DIR, "js"), path.join(WWW_DIR, "js"), {
    recursive: true,
  });

  // Remove any local test live.enc.json from bundled assets so Android proxy fetches fresh remote data
  await rm(path.join(WWW_DIR, "assets", "live.enc.json"), { force: true });

  // Copy Android bridge assets & local Outfit fonts
  await cp(
    path.join(EXTRAS_DIR, "fonts"),
    path.join(WWW_DIR, "assets", "fonts"),
    { recursive: true }
  );
  await cp(
    path.join(EXTRAS_DIR, "android-bridge.css"),
    path.join(WWW_DIR, "css", "android-bridge.css")
  );
  await cp(
    path.join(EXTRAS_DIR, "android-bridge.js"),
    path.join(WWW_DIR, "js", "android-bridge.js")
  );

  // Patch index.html for Android WebView
  let html = await readFile(path.join(ROOT_DIR, "index.html"), "utf8");
  html = replaceExact(
    html,
    '<meta name="viewport" content="width=device-width, initial-scale=1">',
    '<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">',
    "viewport meta"
  );
  html = replaceExact(
    html,
    `  <link rel="preconnect" href="https://fonts.googleapis.com">\n` +
      `  <link rel="preconnect" href="https://fonts.gstatic.com" crossorigin>\n` +
      `  <link href="https://fonts.googleapis.com/css2?family=Outfit:wght@300;400;500;600;700&family=Noto+Sans+SC:wght@300;400;500;600;700&display=swap" rel="stylesheet">\n` +
      `  <link rel="stylesheet" href="css/style.css">`,
    `  <link rel="stylesheet" href="css/style.css">\n` +
      `  <link rel="stylesheet" href="css/android-bridge.css">`,
    "stylesheet & fonts"
  );
  html = replaceExact(
    html,
    `  <script src="js/backgrounds.js" defer></script>\n` +
      `  <script src="js/app.js" defer></script>`,
    `  <script src="js/backgrounds.js" defer></script>\n` +
      `  <script src="js/android-bridge.js" defer></script>\n` +
      `  <script src="js/app.js" defer></script>`,
    "bridge script tag"
  );
  await writeFile(path.join(WWW_DIR, "index.html"), html, "utf8");

  // Patch js/app.js with minimal Android bridge hooks
  let appJs = await readFile(path.join(WWW_DIR, "js", "app.js"), "utf8");

  appJs = replaceExact(
    appJs,
    `    updateSettingsAccess();\n  }\n\n  async function unlockLiveData(passphrase) {`,
    `    updateSettingsAccess();\n` +
      `    window.__sugarAndroidHooks?.onLivePayload?.({\n` +
      `      repo: getSyncRepo(),\n` +
      `      syncToken: liveState.syncToken,\n` +
      `      updatedAt: liveState.updatedAt,\n` +
      `    });\n` +
      `  }\n\n  async function unlockLiveData(passphrase) {`,
    "applyLivePayload hook"
  );

  appJs = replaceExact(
    appJs,
    `      try {\n        sessionStorage.setItem(LIVE_SESSION_KEY, value);\n      } catch (error) {\n        // 隐私模式下忽略\n      }`,
    `      try {\n        sessionStorage.setItem(LIVE_SESSION_KEY, value);\n      } catch (error) {\n        // 隐私模式下忽略\n      }\n` +
      `      window.__sugarAndroidHooks?.onPassphraseUnlocked?.(value);`,
    "unlockLiveData hook"
  );

  appJs = replaceExact(
    appJs,
    `          try {\n            sessionStorage.removeItem(LIVE_SESSION_KEY);\n          } catch (removeError) {\n            // 忽略\n          }`,
    `          try {\n            sessionStorage.removeItem(LIVE_SESSION_KEY);\n          } catch (removeError) {\n            // 忽略\n          }\n` +
      `          window.__sugarAndroidHooks?.onSavedPassphraseInvalid?.();`,
    "invalid saved passphrase hook"
  );

  appJs = replaceExact(
    appJs,
    `  if (document.readyState === "loading") {\n    document.addEventListener("DOMContentLoaded", boot);\n  } else {\n    boot();\n  }`,
    `  window.__sugarAndroidApi = {\n` +
      `    async refreshLiveData() {\n` +
      `      if (liveState.mode === "live" && liveState.passphrase) {\n` +
      `        try {\n` +
      `          const res = await fetch(\`\${LIVE_FILE}?t=\${Date.now()}\`, { cache: "no-store" });\n` +
      `          if (!res.ok) return { status: "error" };\n` +
      `          const file = await res.json();\n` +
      `          if (!file || file.v !== 1 || !file.data) return { status: "error" };\n` +
      `          const changed = !liveState.file || file.data !== liveState.file.data;\n` +
      `          const payload = await decryptLiveFile(file, liveState.passphrase);\n` +
      `          liveState.file = file;\n` +
      `          applyLivePayload(payload);\n` +
      `          return { status: changed ? "updated" : "unchanged" };\n` +
      `        } catch (error) {\n` +
      `          return { status: "error" };\n` +
      `        }\n` +
      `      }\n` +
      `      const hasLive = await initLiveData();\n` +
      `      updateSettingsAccess();\n` +
      `      if (!hasLive) {\n` +
      `        startDemoSequence();\n` +
      `        return { status: "demo" };\n` +
      `      }\n` +
      `      return { status: liveState.mode === "live" ? "updated" : "locked" };\n` +
      `    },\n` +
      `    async openLiveGate() {\n` +
      `      if (liveState.file) {\n` +
      `        showLiveGate();\n` +
      `        return true;\n` +
      `      }\n` +
      `      const hasLive = await initLiveData();\n` +
      `      updateSettingsAccess();\n` +
      `      if (!hasLive) showToast("未检测到实时数据文件，请检查数据源地址");\n` +
      `      return hasLive;\n` +
      `    },\n` +
      `    closeDrawer,\n` +
      `    skipLiveData,\n` +
      `    showToast,\n` +
      `    isDrawerOpen: () => drawerOpen,\n` +
      `    isLiveGateOpen: () => Boolean(els.liveGate && !els.liveGate.hidden),\n` +
      `    getMode: () => liveState.mode,\n` +
      `  };\n\n` +
      `  if (document.readyState === "loading") {\n    document.addEventListener("DOMContentLoaded", boot);\n  } else {\n    boot();\n  }`,
    "expose __sugarAndroidApi"
  );

  await writeFile(path.join(WWW_DIR, "js", "app.js"), appJs, "utf8");
  console.log(`Synced Android web assets to ${WWW_DIR}`);
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
