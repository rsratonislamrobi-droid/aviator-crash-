(() => {
  "use strict";

  const FIRESTORE_PROJECT_ID = "rm-robi-d2a3b";
  const FIRESTORE_BASE = `https://firestore.googleapis.com/v1/projects/${FIRESTORE_PROJECT_ID}/databases/(default)/documents`;

  const STORAGE_KEYS = {
    USERS: "aviator_web_users_v1",
    BETS: "aviator_web_bets_v1",
    ROUNDS: "aviator_web_rounds_v1",
    TXS: "aviator_web_txs_v1",
    SETTINGS: "aviator_web_settings_v1",
    SESSION: "aviator_web_session_v1",
  };

  const DEFAULT_SETTINGS = {
    id: "config",
    minBet: 10,
    maxBet: 50000,
    houseEdgePercent: 5.0,
    maxMultiplier: 250.0,
    demoStartingBalance: 0,
    zeroDefaultStartingBalance: 0,
    maintenanceMode: false,
    liveMaintenanceEnabled: false,
    adminPinHash: "",
    bkashNumber: "01700000000",
    nagadNumber: "01800000000",
    hourly100xCount: 0,
    updatedAt: Date.now(),
  };

  const DOUBLE_FIELDS = new Set([
    "houseEdgePercent",
    "maxMultiplier",
    "targetCrashMultiplier",
    "actualCrashMultiplier",
    "autoCashoutTarget",
    "cashoutMultiplier",
    "crashMultiplier",
    "cashedOutAt",
  ]);

  const INTEGER_FIELDS = new Set([
    "minBet",
    "maxBet",
    "demoStartingBalance",
    "zeroDefaultStartingBalance",
    "hourly100xCount",
    "updatedAt",
    "createdAt",
    "lastActiveAt",
    "roundNumber",
    "phaseStartedAtMs",
    "slotIndex",
    "betAmount",
    "payoutAmount",
    "netProfit",
    "virtualBalance",
    "totalBetsCount",
    "totalWinsCount",
    "totalWagered",
    "totalWon",
    "totalPlayers",
    "totalBetVolume",
    "totalPayoutVolume",
    "amount",
    "id",
  ]);

  const broadcast = typeof BroadcastChannel !== "undefined" ? new BroadcastChannel("aviator_live_sync_v1") : null;

  // --- Pure-JS SHA-256 fallback so hashing works even on file:// origins ---
  function sha256HexSync(ascii) {
    function rightRotate(value, amount) {
      return (value >>> amount) | (value << (32 - amount));
    }
    const maxWord = Math.pow(2, 32);
    const words = [];
    const bytes = new TextEncoder().encode(ascii);
    const asciiBitLength = bytes.length * 8;

    let hash = sha256HexSync.h || [];
    let k = sha256HexSync.k || [];
    let primeCounter = k.length;

    const isComposite = {};
    for (let candidate = 2; primeCounter < 64; candidate++) {
      if (!isComposite[candidate]) {
        for (let i = 0; i < 313; i += candidate) {
          isComposite[i] = candidate;
        }
        hash[primeCounter] = (Math.pow(candidate, 0.5) * maxWord) | 0;
        k[primeCounter++] = (Math.pow(candidate, 1 / 3) * maxWord) | 0;
      }
    }
    sha256HexSync.h = hash;
    sha256HexSync.k = k;

    hash = hash.slice(0, 8);
    const padded = Array.from(bytes);
    padded.push(0x80);
    while (padded.length % 64 !== 56) padded.push(0);
    for (let i = 7; i >= 0; i--) {
      padded.push((asciiBitLength / Math.pow(2, i * 8)) & 0xff);
    }

    for (let i = 0; i < padded.length; i += 64) {
      for (let j = 0; j < 16; j++) {
        words[j] =
          (padded[i + j * 4] << 24) |
          (padded[i + j * 4 + 1] << 16) |
          (padded[i + j * 4 + 2] << 8) |
          padded[i + j * 4 + 3];
      }
      for (let j = 16; j < 64; j++) {
        const s0 = rightRotate(words[j - 15], 7) ^ rightRotate(words[j - 15], 18) ^ (words[j - 15] >>> 3);
        const s1 = rightRotate(words[j - 2], 17) ^ rightRotate(words[j - 2], 19) ^ (words[j - 2] >>> 10);
        words[j] = (words[j - 16] + s0 + words[j - 7] + s1) | 0;
      }

      let [a, b, c, d, e, f, g, h] = hash;
      for (let j = 0; j < 64; j++) {
        const S1 = rightRotate(e, 6) ^ rightRotate(e, 11) ^ rightRotate(e, 25);
        const ch = (e & f) ^ (~e & g);
        const temp1 = (h + S1 + ch + k[j] + words[j]) | 0;
        const S0 = rightRotate(a, 2) ^ rightRotate(a, 13) ^ rightRotate(a, 22);
        const maj = (a & b) ^ (a & c) ^ (b & c);
        const temp2 = (S0 + maj) | 0;
        h = g;
        g = f;
        f = e;
        e = (d + temp1) | 0;
        d = c;
        c = b;
        b = a;
        a = (temp1 + temp2) | 0;
      }
      hash[0] = (hash[0] + a) | 0;
      hash[1] = (hash[1] + b) | 0;
      hash[2] = (hash[2] + c) | 0;
      hash[3] = (hash[3] + d) | 0;
      hash[4] = (hash[4] + e) | 0;
      hash[5] = (hash[5] + f) | 0;
      hash[6] = (hash[6] + g) | 0;
      hash[7] = (hash[7] + h) | 0;
    }

    return hash
      .map((word) => (word >>> 0).toString(16).padStart(8, "0"))
      .join("");
  }

  async function sha256Hex(input) {
    if (window.crypto && window.crypto.subtle) {
      try {
        const buf = await window.crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
        return Array.from(new Uint8Array(buf))
          .map((b) => b.toString(16).padStart(2, "0"))
          .join("");
      } catch (_) {
        return sha256HexSync(input);
      }
    }
    return sha256HexSync(input);
  }

  function escapeHtml(str) {
    return String(str ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;")
      .replace(/'/g, "&#39;");
  }

  function normalizePhoneNumber(raw) {
    return String(raw ?? "")
      .trim()
      .split("")
      .filter((ch) => (ch >= "0" && ch <= "9") || ch === "+")
      .join("");
  }

  function isValidSixDigitPin(raw) {
    return /^\d{6}$/.test(String(raw ?? ""));
  }

  function formatCredits(amount) {
    return "৳" + Math.round(Number(amount) || 0).toLocaleString("en-US");
  }

  function formatSignedCredits(amount) {
    const n = Math.round(Number(amount) || 0);
    return n >= 0 ? "+" + formatCredits(n) : "-" + formatCredits(-n);
  }

  function formatMultiplier(mult) {
    return (Number(mult) || 1).toFixed(2) + "x";
  }

  function formatDate(ms) {
    return new Date(ms).toLocaleString();
  }

  function randomId(prefix) {
    const rand = Math.random().toString(36).slice(2, 10);
    return `${prefix}_${Date.now()}_${rand}`;
  }

  function secureUnitRandom() {
    if (window.crypto && window.crypto.getRandomValues) {
      const arr = new Uint32Array(1);
      window.crypto.getRandomValues(arr);
      return arr[0] / 4294967296;
    }
    return Math.random();
  }

  // --- Firestore REST Helpers (Syncs live_arena, live_bets, rounds, users, transactions, settings with Android) ---
  function encodeFsValue(key, val) {
    if (val === null || val === undefined) return { nullValue: null };
    if (typeof val === "boolean") return { booleanValue: val };
    if (typeof val === "number") {
      if (DOUBLE_FIELDS.has(key)) return { doubleValue: Number(val) };
      if (INTEGER_FIELDS.has(key)) return { integerValue: String(Math.round(val)) };
      return Number.isInteger(val) ? { integerValue: String(val) } : { doubleValue: val };
    }
    return { stringValue: String(val) };
  }

  function encodeFsFields(obj) {
    const fields = {};
    Object.keys(obj).forEach((key) => {
      if (key.startsWith("_")) return;
      if (obj[key] !== undefined) {
        fields[key] = encodeFsValue(key, obj[key]);
      }
    });
    return fields;
  }

  function decodeFsValue(valObj) {
    if (!valObj || typeof valObj !== "object") return null;
    if ("stringValue" in valObj) return valObj.stringValue;
    if ("integerValue" in valObj) return Number(valObj.integerValue);
    if ("doubleValue" in valObj) return Number(valObj.doubleValue);
    if ("booleanValue" in valObj) return Boolean(valObj.booleanValue);
    if ("nullValue" in valObj) return null;
    return null;
  }

  function decodeFsDoc(doc) {
    if (!doc || !doc.fields) return null;
    const out = {};
    Object.keys(doc.fields).forEach((k) => {
      out[k] = decodeFsValue(doc.fields[k]);
    });
    out._updateTime = doc.updateTime || "";
    out._docId = doc.name ? doc.name.split("/").pop() : "";
    return out;
  }

  let cloudReachable = true;
  let cloudPermissionWarned = false;
  let adminSyncError = null;
  let serverClockOffsetMs = 0;

  function serverNowMs() {
    return Date.now() + serverClockOffsetMs;
  }

  function updateClockFromServerUpdateTime(updateTimeIso, reqStartMs, reqEndMs) {
    if (!updateTimeIso) return;
    const serverTs = Date.parse(updateTimeIso);
    const rtt = reqEndMs - reqStartMs;
    if (Number.isFinite(serverTs) && rtt >= 0 && rtt <= 5000) {
      const midpoint = reqStartMs + rtt / 2;
      serverClockOffsetMs = serverTs - midpoint;
    }
  }

  function formatCloudError(err, fallback = "Network or server error. Please try again.") {
    const msg = err && err.message ? err.message : String(err || "");
    if (msg === "QUOTA_EXCEEDED") {
      return "Firebase project rm-robi-d2a3b reached its daily free Spark quota (429 Quota exceeded). Wait for daily reset or upgrade to Blaze plan in Firebase Console.";
    }
    if (msg === "PERMISSION_DENIED") {
      return "Firestore permission denied on rm-robi-d2a3b. Publish allow rules in Firebase Console.";
    }
    if (err && err.name === "AbortError") {
      return "Network slow or timed out. Check connection and try again.";
    }
    return msg || fallback;
  }

  async function calibrateClockViaHttpHead() {
    try {
      if (typeof window === "undefined" || !window.location || window.location.protocol === "file:") return;
      const t0 = Date.now();
      const resp = await fetchWithTimeout(window.location.href, { method: "HEAD", cache: "no-store" }, 4000);
      const t1 = Date.now();
      const dateHdr = resp.headers && resp.headers.get("date");
      if (dateHdr) {
        const srv = Date.parse(dateHdr);
        const rtt = t1 - t0;
        if (Number.isFinite(srv) && rtt >= 0 && rtt <= 5000) {
          serverClockOffsetMs = srv - (t0 + rtt / 2);
        }
      }
    } catch (_) {}
  }

  async function fetchWithTimeout(url, options = {}, timeoutMs = 8000) {
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;
    try {
      return await fetch(url, controller ? { ...options, signal: controller.signal } : options);
    } finally {
      if (timer) clearTimeout(timer);
    }
  }

  function throwIfHttpError(resp) {
    if (resp.status === 403) {
      cloudPermissionWarned = true;
      throw new Error("PERMISSION_DENIED");
    }
    if (resp.status === 429) {
      throw new Error("QUOTA_EXCEEDED");
    }
    if (!resp.ok) throw new Error(`HTTP_${resp.status}`);
  }

  async function fsGetDoc(path, timeoutMs = 8000) {
    const resp = await fetchWithTimeout(`${FIRESTORE_BASE}/${path}`, {}, timeoutMs);
    if (resp.status === 404) return null;
    throwIfHttpError(resp);
    const data = await resp.json();
    cloudReachable = true;
    return decodeFsDoc(data);
  }

  async function fsSetDoc(path, obj, options = {}, timeoutMs = 10000) {
    const params = [];
    if (options.mergeFields) {
      options.mergeFields.forEach((f) => params.push(`updateMask.fieldPaths=${encodeURIComponent(f)}`));
    }
    if (options.exists === false) {
      params.push("currentDocument.exists=false");
    } else if (options.updateTime) {
      params.push(`currentDocument.updateTime=${encodeURIComponent(options.updateTime)}`);
    }
    const qs = params.length ? `?${params.join("&")}` : "";
    const t0 = Date.now();
    const resp = await fetchWithTimeout(
      `${FIRESTORE_BASE}/${path}${qs}`,
      {
        method: "PATCH",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ fields: encodeFsFields(obj) }),
      },
      timeoutMs
    );
    const t1 = Date.now();
    if (resp.status === 403) {
      cloudPermissionWarned = true;
      throw new Error("PERMISSION_DENIED");
    }
    if (resp.status === 429) {
      throw new Error("QUOTA_EXCEEDED");
    }
    if (resp.status === 409 || resp.status === 412 || resp.status === 400) {
      return { conflict: true };
    }
    if (!resp.ok) throw new Error(`HTTP_${resp.status}`);
    const data = await resp.json();
    cloudReachable = true;
    const decoded = decodeFsDoc(data);
    if (decoded && decoded._updateTime) {
      updateClockFromServerUpdateTime(decoded._updateTime, t0, t1);
    }
    return { doc: decoded };
  }

  async function fsDeleteDoc(path, timeoutMs = 8000) {
    const resp = await fetchWithTimeout(`${FIRESTORE_BASE}/${path}`, { method: "DELETE" }, timeoutMs);
    if (resp.status === 404) return;
    throwIfHttpError(resp);
  }

  async function fsListCollection(colPath, pageSize = 80, timeoutMs = 9000) {
    const resp = await fetchWithTimeout(`${FIRESTORE_BASE}/${colPath}?pageSize=${pageSize}`, {}, timeoutMs);
    throwIfHttpError(resp);
    const data = await resp.json();
    cloudReachable = true;
    return (data.documents || []).map(decodeFsDoc).filter(Boolean);
  }

  async function fsListCollectionOrdered(collectionId, orderField, limitCount = 80, timeoutMs = 9000) {
    const body = {
      structuredQuery: {
        from: [{ collectionId }],
        orderBy: [{ field: { fieldPath: orderField }, direction: "DESCENDING" }],
        limit: limitCount,
      },
    };
    const resp = await fetchWithTimeout(
      `${FIRESTORE_BASE}:runQuery`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      },
      timeoutMs
    );
    throwIfHttpError(resp);
    const rows = await resp.json();
    cloudReachable = true;
    return rows.filter((r) => r.document).map((r) => decodeFsDoc(r.document)).filter(Boolean);
  }

  async function fsRunEqualityQuery(collectionId, fieldPath, value, valueType = "stringValue", timeoutMs = 8000, limitCount = 60) {
    const body = {
      structuredQuery: {
        from: [{ collectionId }],
        where: {
          fieldFilter: {
            field: { fieldPath },
            op: "EQUAL",
            value: { [valueType]: valueType === "integerValue" ? String(value) : value },
          },
        },
        limit: limitCount,
      },
    };
    const resp = await fetchWithTimeout(
      `${FIRESTORE_BASE}:runQuery`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      },
      timeoutMs
    );
    throwIfHttpError(resp);
    const rows = await resp.json();
    cloudReachable = true;
    return rows.filter((r) => r.document).map((r) => decodeFsDoc(r.document)).filter(Boolean);
  }

  // --- Storage Layer ---
  function readJson(key, fallback) {
    try {
      const raw = localStorage.getItem(key);
      return raw ? JSON.parse(raw) : fallback;
    } catch (_) {
      return fallback;
    }
  }

  function writeJson(key, value) {
    localStorage.setItem(key, JSON.stringify(value));
  }

  function getSettings() {
    const stored = readJson(STORAGE_KEYS.SETTINGS, {});
    const merged = { ...DEFAULT_SETTINGS, ...stored };
    merged.maintenanceMode = false;
    merged.liveMaintenanceEnabled = false;
    merged.demoStartingBalance = 0;
    merged.zeroDefaultStartingBalance = 0;
    return merged;
  }

  function saveSettings(next) {
    const merged = { ...getSettings(), ...next, updatedAt: Date.now() };
    merged.maintenanceMode = false;
    merged.liveMaintenanceEnabled = false;
    merged.demoStartingBalance = 0;
    merged.zeroDefaultStartingBalance = 0;
    writeJson(STORAGE_KEYS.SETTINGS, merged);
    return merged;
  }

  function getUsers() {
    return readJson(STORAGE_KEYS.USERS, []);
  }

  function saveUsers(users) {
    writeJson(STORAGE_KEYS.USERS, users);
  }

  function upsertUserCache(user) {
    const users = getUsers();
    const idx = users.findIndex((u) => u.userId === user.userId);
    if (idx === -1) users.push(user);
    else users[idx] = user;
    saveUsers(users);
  }

  function getBets() {
    return readJson(STORAGE_KEYS.BETS, []);
  }

  function saveBets(bets) {
    writeJson(STORAGE_KEYS.BETS, bets.slice(0, 300));
  }

  function getRounds() {
    return readJson(STORAGE_KEYS.ROUNDS, []);
  }

  function saveRounds(rounds) {
    writeJson(STORAGE_KEYS.ROUNDS, rounds.slice(0, 150));
  }

  function getTransactions() {
    return readJson(STORAGE_KEYS.TXS, []);
  }

  function saveTransactions(txs) {
    writeJson(STORAGE_KEYS.TXS, txs.slice(0, 300));
  }

  function getSession() {
    return readJson(STORAGE_KEYS.SESSION, { type: "logged_out" });
  }

  function setSession(session) {
    writeJson(STORAGE_KEYS.SESSION, session);
  }

  // --- Toast Helper ---
  function showToast(message, variant = "default") {
    const container = document.getElementById("toast-container");
    const el = document.createElement("div");
    el.className = `toast ${variant}`;
    el.textContent = message;
    container.appendChild(el);
    setTimeout(() => {
      el.remove();
    }, 3200);
  }

  // --- App State ---
  let isRegisterMode = false;
  let currentRoute = "game";
  let walletTab = "DEPOSIT";
  let selectedChannel = "bKash";
  let profileHistoryTab = "BETS";
  let adminTab = "dashboard";
  let adminBetFilter = "ALL";
  let flightLoopHandle = null;
  let cloudPollHandle = null;
  let metaPollHandle = null;
  let adminPollHandle = null;

  const SCHEDULE_EPOCH_MS = 1735689600000;
  const BLOCK_DURATION_MS = 900000;
  const ROUNDS_PER_BLOCK = 120;
  const WAITING_MS = 4800;
  const CRASHED_MS = 3000;
  const MIN_FLIGHT_MS = 200;
  const GROWTH_RATE = 0.088;

  let cachedScheduleKey = "";
  let cachedScheduleBlock = [];

  let remoteLiveBets = [];
  let resetHandledRound = -1;
  let takeoffHandledRound = -1;
  let crashSettledRound = -1;
  let metaPollInFlight = false;
  let adminPollInFlight = false;
  let walletSubmitInFlight = false;
  let hadRealBetsInRound = false;
  let fetchedLiveBetsRound = -1;
  let cachedBotKey = "";
  let cachedBotPlayers = [];

  const arena = {
    phase: "WAITING",
    roundNumber: 1,
    countdownSeconds: 4.8,
    currentMultiplier: 1.0,
    crashPoint: 2.0,
    flightElapsedSec: 0.0,
    currentSeedHash: "",
    currentRoundPoolSize: 0,
    currentRoundPayoutCap: Number.MAX_SAFE_INTEGER,
    currentRoundDistinctRealPlayers: 0,
    poolCapForcedCrash: false,
    livePlayers: [],
    recentRounds: [],
    slots: {
      1: {
        slotIndex: 1,
        betAmount: 100,
        autoMode: false,
        autoCashoutEnabled: false,
        autoCashoutTarget: 2.0,
        status: "IDLE",
        cashedOutMultiplier: 0,
        payoutAmount: 0,
        queuedForRoundNumber: 0,
      },
      2: {
        slotIndex: 2,
        betAmount: 200,
        autoMode: false,
        autoCashoutEnabled: false,
        autoCashoutTarget: 2.0,
        status: "IDLE",
        cashedOutMultiplier: 0,
        payoutAmount: 0,
        queuedForRoundNumber: 0,
      },
    },
  };

  function getCurrentUser() {
    const session = getSession();
    if (session.type !== "player" || !session.userId) return null;
    return getUsers().find((u) => u.userId === session.userId) || null;
  }

  function updateCurrentUser(updater) {
    const session = getSession();
    if (session.type !== "player") return null;
    const users = getUsers();
    const idx = users.findIndex((u) => u.userId === session.userId);
    if (idx === -1) return null;
    users[idx] = updater(users[idx]);
    saveUsers(users);
    return users[idx];
  }

  async function syncUserToCloud(user, mergeFields = null) {
    await fsSetDoc(`users/${user.userId}`, user, mergeFields ? { mergeFields } : {});
  }

  // --- Shared Cloud Polling & Sync (Zero-Quota Round Schedule + Gentle Player Metadata Poll) ---
  async function syncSettingsFromCloud() {
    try {
      const cfg = await fsGetDoc("game_settings/config", 7000);
      if (cfg) {
        saveSettings({
          ...cfg,
          maintenanceMode: false,
          liveMaintenanceEnabled: false,
          demoStartingBalance: 0,
          zeroDefaultStartingBalance: 0,
        });
      }
    } catch (_) {}
  }

  async function syncGlobalRoundsFromCloud() {
    try {
      const rounds = await fsListCollectionOrdered("rounds", "roundNumber", 24, 8000).catch(() =>
        fsListCollection("rounds", 40, 8000)
      );
      rounds.sort((a, b) => (b.roundNumber || 0) - (a.roundNumber || 0));
      saveRounds(rounds);
    } catch (_) {}
  }

  async function fetchCurrentRoundLiveBets(roundNum) {
    if (!roundNum || roundNum <= 0 || fetchedLiveBetsRound === roundNum) return;
    fetchedLiveBetsRound = roundNum;
    try {
      const bets = await fsRunEqualityQuery("live_bets", "roundNumber", roundNum, "integerValue", 6000, 60);
      remoteLiveBets = bets;
      rebuildLivePlayers();
    } catch (_) {}
  }

  async function syncPlayerWalletTransactions(userId) {
    const remoteTxs = await fsRunEqualityQuery("wallet_transactions", "userId", userId, "stringValue", 8000, 60);
    if (remoteTxs) {
      const others = getTransactions().filter((t) => t.userId !== userId);
      const merged = [...remoteTxs, ...others].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
      saveTransactions(merged);
      if (currentRoute === "wallet") renderWalletScreen();
    }
  }

  async function pollCloudMetadata(forceTxs = false) {
    if (metaPollInFlight) return;
    metaPollInFlight = true;
    try {
      const user = getCurrentUser();
      if (!user) return;
      const remoteUser = await fsGetDoc(`users/${user.userId}`, 8000);
      if (remoteUser) {
        upsertUserCache(remoteUser);
        if (remoteUser.accountStatus === "SUSPENDED") {
          renderAppRoot();
        } else if (currentRoute === "game") {
          renderGameHeaderAndSlots();
        } else if (currentRoute === "wallet") {
          renderWalletScreen();
        }
      }
      const hasPendingTx = getTransactions().some((t) => t.userId === user.userId && t.status === "PENDING");
      if (forceTxs || currentRoute === "wallet" || hasPendingTx) {
        await syncPlayerWalletTransactions(user.userId);
      }
    } catch (_) {
    } finally {
      metaPollInFlight = false;
    }
  }

  function startCloudPolling() {
    if (!metaPollHandle) {
      calibrateClockViaHttpHead();
      syncSettingsFromCloud();
      pollCloudMetadata(true);
      metaPollHandle = setInterval(() => {
        if (getSession().type === "player") {
          pollCloudMetadata(false);
        }
      }, 15000);
    }
  }

  function stopCloudPolling() {
    if (cloudPollHandle) {
      clearInterval(cloudPollHandle);
      cloudPollHandle = null;
    }
    if (metaPollHandle) {
      clearInterval(metaPollHandle);
      metaPollHandle = null;
    }
  }

  function startAdminPolling() {
    if (adminPollHandle) return;
    adminPollHandle = setInterval(() => {
      if (getSession().type === "admin" && adminTab === "requests") {
        syncAdminRequestsOnly({ background: true });
      }
    }, 20000);
  }

  function stopAdminPolling() {
    if (adminPollHandle) {
      clearInterval(adminPollHandle);
      adminPollHandle = null;
    }
  }

  if (broadcast) {
    broadcast.onmessage = (ev) => {
      if (!ev || !ev.data) return;
      if (ev.data.type === "BETS_REFRESH" && arena.roundNumber > 0) {
        fetchedLiveBetsRound = -1;
        fetchCurrentRoundLiveBets(arena.roundNumber);
      }
    };
  }

  // --- Navigation & View Switching ---
  function renderAppRoot() {
    const authView = document.getElementById("auth-view");
    const suspendedView = document.getElementById("suspended-view");
    const playerShell = document.getElementById("player-shell");
    const adminView = document.getElementById("admin-view");

    authView.classList.add("hidden");
    suspendedView.classList.add("hidden");
    playerShell.classList.add("hidden");
    adminView.classList.add("hidden");

    const session = getSession();
    if (session.type === "admin") {
      stopFlightLoop();
      stopCloudPolling();
      adminView.classList.remove("hidden");
      syncAndRenderAdminPanel();
      startAdminPolling();
      return;
    }

    stopAdminPolling();

    if (session.type === "player") {
      const user = getCurrentUser();
      if (!user) {
        setSession({ type: "logged_out" });
        stopFlightLoop();
        stopCloudPolling();
        authView.classList.remove("hidden");
        updateAuthHint();
        return;
      }
      if (user.accountStatus === "SUSPENDED") {
        stopFlightLoop();
        stopCloudPolling();
        suspendedView.classList.remove("hidden");
        return;
      }
      playerShell.classList.remove("hidden");
      syncRecentRoundsFromStorage();
      switchPlayerRoute(currentRoute);
      startCloudPolling();
      startFlightLoop();
      return;
    }

    stopFlightLoop();
    stopCloudPolling();
    authView.classList.remove("hidden");
    updateAuthHint();
  }

  function switchPlayerRoute(route) {
    currentRoute = route;
    document.querySelectorAll(".route-view").forEach((el) => el.classList.add("hidden"));
    document.getElementById(`route-${route}`).classList.remove("hidden");
    document.querySelectorAll(".nav-item").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.route === route);
    });

    if (route === "game") {
      renderGameHeaderAndSlots();
      renderRoundHistoryStrip();
      renderLivePlayers();
    } else if (route === "wallet") {
      renderWalletScreen();
      pollCloudMetadata(true);
    } else if (route === "profile") {
      renderProfileScreen();
    }
  }

  // --- Auth Flow ---
  async function updateAuthHint() {
    await syncSettingsFromCloud();
    const settings = getSettings();
    const hint = document.getElementById("auth-hint");
    if (!isRegisterMode && !settings.adminPinHash) {
      hint.textContent = "Admin first-time setup: enter 'admin' and any 4+ char password to claim Admin access.";
      hint.classList.remove("hidden");
    } else {
      hint.classList.add("hidden");
    }
  }

  function setAuthMode(register) {
    isRegisterMode = register;
    document.getElementById("tab-login-btn").classList.toggle("active", !register);
    document.getElementById("tab-register-btn").classList.toggle("active", register);
    document.getElementById("auth-name-group").classList.toggle("hidden", !register);
    document.getElementById("auth-password-label").textContent = register ? "6-Digit Password" : "Password";
    document.getElementById("auth-password").placeholder = register ? "6 digits (e.g. 123456)" : "Enter password";
    document.getElementById("auth-submit-btn").textContent = register ? "Create Account & Play" : "Login & Play";
    document.getElementById("auth-error").classList.add("hidden");
    updateAuthHint();
  }

  async function handleAuthSubmit(e) {
    e.preventDefault();
    const errorBox = document.getElementById("auth-error");
    errorBox.classList.add("hidden");

    const rawPhone = document.getElementById("auth-phone").value.trim();
    const rawName = document.getElementById("auth-name").value.trim();
    const rawPassword = document.getElementById("auth-password").value;

    await syncSettingsFromCloud();

    // Admin login / first-run claim
    if (!isRegisterMode && rawPhone.toLowerCase() === "admin") {
      const settings = getSettings();
      const trimmedPass = rawPassword.trim();
      if (!settings.adminPinHash) {
        if (trimmedPass.length < 4) {
          errorBox.textContent = "Admin password must be at least 4 characters.";
          errorBox.classList.remove("hidden");
          return;
        }
        const newHash = await sha256Hex(trimmedPass);
        const updated = saveSettings({ adminPinHash: newHash });
        try {
          await fsSetDoc("game_settings/config", updated);
        } catch (_) {}
        setSession({ type: "admin" });
        document.getElementById("auth-form").reset();
        showToast("Admin password configured.", "success");
        renderAppRoot();
        return;
      }
      const passHash = await sha256Hex(trimmedPass);
      if (passHash === settings.adminPinHash) {
        setSession({ type: "admin" });
        document.getElementById("auth-form").reset();
        renderAppRoot();
      } else {
        errorBox.textContent = "Invalid credentials. Please check and try again.";
        errorBox.classList.remove("hidden");
      }
      return;
    }

    if (rawPhone.toLowerCase() === "admin") {
      errorBox.textContent = "Reserved ID. Enter a valid phone number.";
      errorBox.classList.remove("hidden");
      return;
    }

    const phone = normalizePhoneNumber(rawPhone);
    if (phone.length < 6 || phone.length > 16) {
      errorBox.textContent = "Enter a valid phone number (6–16 digits).";
      errorBox.classList.remove("hidden");
      return;
    }
    if (!isValidSixDigitPin(rawPassword)) {
      errorBox.textContent = "Password must be exactly 6 digits.";
      errorBox.classList.remove("hidden");
      return;
    }

    const pinHash = await sha256Hex(rawPassword);

    let remoteUser = null;
    let remoteQueryError = null;
    try {
      const found = await fsRunEqualityQuery("users", "phoneNumber", phone, "stringValue", 8000, 10);
      if (found.length > 0) {
        remoteUser = found[0];
        upsertUserCache(remoteUser);
      }
    } catch (err) {
      remoteQueryError = err;
      if (err && (err.message === "PERMISSION_DENIED" || err.message === "QUOTA_EXCEEDED")) {
        errorBox.textContent = formatCloudError(err);
        errorBox.classList.remove("hidden");
        return;
      }
    }

    const users = getUsers();
    const existing = remoteUser || users.find((u) => u.phoneNumber === phone);

    if (isRegisterMode) {
      if (remoteQueryError && !existing) {
        errorBox.textContent = formatCloudError(remoteQueryError, "Slow network: could not verify account with server. Please try again.");
        errorBox.classList.remove("hidden");
        return;
      }
      if (existing) {
        errorBox.textContent = "This phone number is already registered. Please switch to Login.";
        errorBox.classList.remove("hidden");
        return;
      }
      const safeName = (rawName || `Pilot ${phone.slice(-4)}`).slice(0, 40);
      if (safeName.length < 2) {
        errorBox.textContent = "Name must be at least 2 characters.";
        errorBox.classList.remove("hidden");
        return;
      }
      const now = Date.now();
      const newUser = {
        userId: randomId("usr"),
        displayName: safeName,
        phoneNumber: phone,
        passwordHash: pinHash,
        virtualBalance: 0,
        totalBetsCount: 0,
        totalWinsCount: 0,
        totalWagered: 0,
        totalWon: 0,
        accountStatus: "ACTIVE",
        lastActiveAt: now,
        createdAt: now,
        updatedAt: now,
      };
      try {
        await syncUserToCloud(newUser);
      } catch (err) {
        errorBox.textContent = formatCloudError(err, "Could not register account in cloud. Check internet connection.");
        errorBox.classList.remove("hidden");
        return;
      }
      upsertUserCache(newUser);
      setSession({ type: "player", userId: newUser.userId });
      document.getElementById("auth-form").reset();
      currentRoute = "game";
      renderAppRoot();
    } else {
      if (!existing) {
        errorBox.textContent = remoteQueryError
          ? formatCloudError(remoteQueryError, "Slow network: could not reach server to sign in.")
          : "Account not found for this phone number. Please Register first.";
        errorBox.classList.remove("hidden");
        return;
      }
      if (existing.passwordHash !== pinHash) {
        errorBox.textContent = "Incorrect 6-digit password. Please try again.";
        errorBox.classList.remove("hidden");
        return;
      }
      if (existing.accountStatus === "SUSPENDED") {
        errorBox.textContent = "This account is suspended by Admin.";
        errorBox.classList.remove("hidden");
        return;
      }
      existing.lastActiveAt = Date.now();
      existing.updatedAt = Date.now();
      upsertUserCache(existing);
      syncUserToCloud(existing, ["lastActiveAt", "updatedAt"]).catch(() => {});
      setSession({ type: "player", userId: existing.userId });
      document.getElementById("auth-form").reset();
      currentRoute = "game";
      renderAppRoot();
    }
  }

  // --- Shared Deterministic Quota-Free Round Schedule (Matches Android AviatorRoundSchedule) ---
  function syncRecentRoundsFromStorage() {
    if (arena.recentRounds.length > 0) return;
    const snap = computeScheduledArenaAt(serverNowMs(), getSettings());
    arena.recentRounds = snap.completedHistory;
  }

  function deterministicOutcome(roundNumber, houseEdgePercent, maxMultiplier) {
    const hashHex = sha256HexSync(`GLOBAL_AVIATOR_ROUND_SEED:${roundNumber}`);
    const shortHash = hashHex.slice(0, 16);
    const rawBits = parseInt(hashHex.slice(0, 8), 16) || 500000;
    const safeMax = Math.max(5.0, Math.min(10000.0, Number(maxMultiplier) || 250.0));

    if (roundNumber % 5 === 0 && safeMax >= 105.0) {
      const frac = (Math.abs(rawBits) % 14096) / 100.0;
      const megaCrash = Math.max(105.0, Math.min(safeMax, Math.round(Math.min(safeMax, 105.0 + frac) * 100) / 100));
      return { crashPoint: megaCrash, seedHash: shortHash };
    }

    const u = ((Math.abs(rawBits) % 9998) + 1) / 10000.0;
    const edgeFraction = Math.max(1.0, Math.min(50.0, Number(houseEdgePercent) || 5.0)) / 100.0;
    const edgeFactor = Math.max(0.5, Math.min(0.99, 1.0 - edgeFraction));
    const raw = u < edgeFraction ? 1.0 : Math.max(1.01, Math.min(safeMax, edgeFactor / (1.0 - u)));
    const rounded = Math.max(1.0, Math.min(safeMax, Math.round(raw * 100) / 100));
    return { crashPoint: rounded, seedHash: shortHash };
  }

  function buildScheduleBlock(blockIdx, houseEdgePercent, maxMultiplier) {
    const rounds = [];
    const baseRound = blockIdx * ROUNDS_PER_BLOCK + 1;
    let cursorMs = 0;
    let localIdx = 0;

    while (cursorMs < BLOCK_DURATION_MS) {
      const roundNum = baseRound + localIdx;
      const { crashPoint, seedHash } = deterministicOutcome(roundNum, houseEdgePercent, maxMultiplier);
      const baseFlightMs =
        crashPoint <= 1.0
          ? MIN_FLIGHT_MS
          : Math.max(MIN_FLIGHT_MS, Math.round((Math.log(crashPoint) / GROWTH_RATE) * 1000));
      const fullRoundMs = WAITING_MS + baseFlightMs + CRASHED_MS;
      const remainingMs = BLOCK_DURATION_MS - cursorMs;

      if (fullRoundMs <= remainingMs) {
        rounds.push({
          roundNumber: roundNum,
          startOffsetMs: cursorMs,
          endOffsetMs: cursorMs + fullRoundMs,
          waitingMs: WAITING_MS,
          flightMs: baseFlightMs,
          crashedMs: CRASHED_MS,
          crashPoint,
          seedHash,
        });
        cursorMs += fullRoundMs;
      } else if (remainingMs >= WAITING_MS + MIN_FLIGHT_MS + CRASHED_MS) {
        const fitFlightMs = remainingMs - WAITING_MS - CRASHED_MS;
        const fitCrash = Math.max(
          1.0,
          Math.min(maxMultiplier, Math.round(Math.exp(GROWTH_RATE * (fitFlightMs / 1000.0)) * 100) / 100)
        );
        rounds.push({
          roundNumber: roundNum,
          startOffsetMs: cursorMs,
          endOffsetMs: BLOCK_DURATION_MS,
          waitingMs: WAITING_MS,
          flightMs: fitFlightMs,
          crashedMs: CRASHED_MS,
          crashPoint: fitCrash,
          seedHash,
        });
        cursorMs = BLOCK_DURATION_MS;
      } else {
        if (rounds.length > 0) {
          const last = rounds[rounds.length - 1];
          last.crashedMs += remainingMs;
          last.endOffsetMs = BLOCK_DURATION_MS;
        }
        cursorMs = BLOCK_DURATION_MS;
      }
      localIdx++;
    }
    return rounds;
  }

  function getOrBuildScheduleBlock(blockIdx, houseEdgePercent, maxMultiplier) {
    const key = `${blockIdx}:${houseEdgePercent}:${maxMultiplier}`;
    if (cachedScheduleKey === key && cachedScheduleBlock.length > 0) {
      return cachedScheduleBlock;
    }
    cachedScheduleKey = key;
    cachedScheduleBlock = buildScheduleBlock(blockIdx, houseEdgePercent, maxMultiplier);
    return cachedScheduleBlock;
  }

  function findRoundIndex(rounds, offsetInBlock) {
    let lo = 0;
    let hi = rounds.length - 1;
    while (lo <= hi) {
      const mid = (lo + hi) >>> 1;
      const item = rounds[mid];
      if (offsetInBlock < item.startOffsetMs) hi = mid - 1;
      else if (offsetInBlock >= item.endOffsetMs) lo = mid + 1;
      else return mid;
    }
    return Math.max(0, rounds.length - 1);
  }

  function computeScheduledArenaAt(nowMs, settings) {
    const elapsedSinceEpoch = Math.max(0, nowMs - SCHEDULE_EPOCH_MS);
    const blockIdx = Math.floor(elapsedSinceEpoch / BLOCK_DURATION_MS);
    const offsetInBlock = elapsedSinceEpoch % BLOCK_DURATION_MS;

    const safeEdge = Math.round(Math.max(1.0, Math.min(50.0, Number(settings.houseEdgePercent) || 5.0)) * 10) / 10;
    const safeMax = Math.round(Math.max(5.0, Math.min(10000.0, Number(settings.maxMultiplier) || 250.0)) * 10) / 10;

    const blockRounds = getOrBuildScheduleBlock(blockIdx, safeEdge, safeMax);
    const activeIndex = findRoundIndex(blockRounds, offsetInBlock);
    const current = blockRounds[activeIndex];
    const posInRoundMs = Math.max(0, offsetInBlock - current.startOffsetMs);

    const completedHistory = [];
    for (let i = activeIndex - 1; i >= 0 && completedHistory.length < 24; i--) {
      const r = blockRounds[i];
      completedHistory.push({ roundNumber: r.roundNumber, crashMultiplier: r.crashPoint, seedHash: r.seedHash });
    }
    if (completedHistory.length < 24 && blockIdx > 0) {
      const prevRounds = buildScheduleBlock(blockIdx - 1, safeEdge, safeMax);
      for (let i = prevRounds.length - 1; i >= 0 && completedHistory.length < 24; i--) {
        const r = prevRounds[i];
        completedHistory.push({ roundNumber: r.roundNumber, crashMultiplier: r.crashPoint, seedHash: r.seedHash });
      }
    }

    if (posInRoundMs < current.waitingMs) {
      return {
        roundNumber: current.roundNumber,
        phase: "WAITING",
        countdownSeconds: Math.max(0, (current.waitingMs - posInRoundMs) / 1000.0),
        currentMultiplier: 1.0,
        crashPoint: current.crashPoint,
        flightElapsedSec: 0.0,
        seedHash: current.seedHash,
        completedHistory,
      };
    }
    if (posInRoundMs < current.waitingMs + current.flightMs) {
      const flyElapsedSec = Math.max(0, (posInRoundMs - current.waitingMs) / 1000.0);
      const displayMult = Math.max(
        1.0,
        Math.min(current.crashPoint, Math.round(Math.exp(GROWTH_RATE * flyElapsedSec) * 100) / 100)
      );
      return {
        roundNumber: current.roundNumber,
        phase: "FLYING",
        countdownSeconds: 0.0,
        currentMultiplier: displayMult,
        crashPoint: current.crashPoint,
        flightElapsedSec: flyElapsedSec,
        seedHash: current.seedHash,
        completedHistory,
      };
    }
    return {
      roundNumber: current.roundNumber,
      phase: "CRASHED",
      countdownSeconds: 0.0,
      currentMultiplier: current.crashPoint,
      crashPoint: current.crashPoint,
      flightElapsedSec: current.flightMs / 1000.0,
      seedHash: current.seedHash,
      completedHistory,
    };
  }

  const BOT_PLAYER_COUNT = 200;
  const WAITING_DURATION_SEC = 4.8;

  function mulberry32(seed) {
    let a = seed | 0;
    return function () {
      a = (a + 0x6d2b79f5) | 0;
      let t = Math.imul(a ^ (a >>> 15), a | 1);
      t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  function computeDeterministicBotShowcaseCrash(roundNumber, seedHash) {
    const hex = sha256HexSync(`BOT_SHOWCASE:${roundNumber}:${seedHash || ""}`).slice(0, 8);
    const bits = parseInt(hex, 16) || 5000;
    const frac = (Math.abs(bits) % 14096) / 100.0;
    return Math.round((105.0 + frac) * 100) / 100;
  }

  function generateDeterministicBotPlayers(roundNumber, seedHash) {
    const seedHex = sha256HexSync(`BOTS:${roundNumber}:${seedHash || ""}`).slice(0, 8);
    const seedInt = parseInt(seedHex, 16) || 1337;
    const rng = mulberry32(seedInt);

    const betPool = [
      50, 80, 100, 100, 120, 150, 200, 200, 250, 300,
      350, 450, 500, 500, 680, 750, 1000, 1200, 1500,
      2000, 2500, 3500, 5000, 7500, 10000,
    ];
    const baseNames = [
      "Rafi_77", "SakibBD", "Nadia_X", "Tanvir99", "MehediPro",
      "Arif_King", "Siam24", "Faysal_01", "Mitu_BD", "ShakilX",
      "Hasan_VIP", "Sumon99", "Tarek_Jet", "RonyBD", "Nusrat_K",
      "Imran_Pro", "Jihad77", "Kawsar_X", "Babu_007", "Shuvo_99",
      "Ashik_BD", "Farhan88", "Mim_24", "RakibPro", "Sohel_07",
      "FahimX", "Sadia_99", "Monir_BD", "Noman_VIP", "Alamin77",
      "Liton_22", "Kader_X", "Emon_BD", "RashedPro", "Tania_09",
      "Jony_88", "NasirBD", "Kamal_VIP", "Pappu_77", "Sajib_X",
      "Munna99", "Rana_BD", "Zihad_Pro", "Biplob_01", "Mizan_88",
      "Arman_BD", "Sabina_X", "Habib77", "YasinPro", "BD_Tiger",
    ];

    const list = [];
    for (let idx = 0; idx < BOT_PLAYER_COUNT; idx++) {
      const bet = Math.min(10000, Math.max(50, betPool[Math.min(betPool.length - 1, Math.floor(rng() * betPool.length))]));
      let rawTarget;
      if (idx < 105) rawTarget = 1.12 + rng() * 3.38;
      else if (idx < 160) rawTarget = 4.5 + rng() * 20.5;
      else if (idx < 185) rawTarget = 25.0 + rng() * 70.0;
      else rawTarget = 100.0 + rng() * 145.95;

      const target = Math.max(1.1, Math.min(245.95, Math.round(rawTarget * 100) / 100));
      const base = baseNames[idx % baseNames.length];
      const name = idx < baseNames.length ? base : `${base}_${10 + idx}`;
      list.push({
        id: `bot_${roundNumber}_${idx}`,
        playerName: name,
        betAmount: bet,
        targetCashout: target,
        cashedOutAt: null,
        payoutAmount: 0,
        isCurrentUser: false,
        isBot: true,
      });
    }
    return list;
  }

  function getOrBuildBotPlayers(roundNumber, seedHash) {
    const key = `${roundNumber}:${seedHash || ""}`;
    if (cachedBotKey === key && cachedBotPlayers.length === BOT_PLAYER_COUNT) {
      return cachedBotPlayers;
    }
    cachedBotKey = key;
    cachedBotPlayers = generateDeterministicBotPlayers(roundNumber, seedHash);
    return cachedBotPlayers;
  }

  function updateBotCashoutsForMultiplier(roundNumber, seedHash, displayMult) {
    const bots = getOrBuildBotPlayers(roundNumber, seedHash);
    let changed = false;
    for (let i = 0; i < bots.length; i++) {
      const bot = bots[i];
      if (bot.cashedOutAt == null && displayMult >= bot.targetCashout) {
        bot.cashedOutAt = bot.targetCashout;
        bot.payoutAmount = Math.round(bot.betAmount * bot.targetCashout);
        changed = true;
      }
    }
    if (changed) {
      rebuildLivePlayers();
    }
  }

  function recomputeRealUserPoolMetrics() {
    const settings = getSettings();
    const realPlayers = arena.livePlayers.filter((p) => !p.isBot);
    const prePool = realPlayers.reduce((sum, p) => sum + p.betAmount, 0);
    const retentionRatio = Math.max(1.0, Math.min(50.0, settings.houseEdgePercent)) / 100.0;
    const minHouseRetention = Math.ceil(prePool * retentionRatio);
    arena.currentRoundPoolSize = prePool;
    arena.currentRoundPayoutCap = Math.max(0, prePool - minHouseRetention);
    arena.currentRoundDistinctRealPlayers = new Set(
      realPlayers.map((p) => String(p.id).split("_").slice(1, -1).join("_"))
    ).size;
    hadRealBetsInRound =
      realPlayers.length > 0 ||
      remoteLiveBets.some((b) => b.roundNumber === arena.roundNumber) ||
      arena.slots[1].status === "ACTIVE_IN_FLIGHT" ||
      arena.slots[2].status === "ACTIVE_IN_FLIGHT";
    arena.poolCapForcedCrash = false;
  }

  function rebuildLivePlayers() {
    const user = getCurrentUser();
    const currentUserId = user ? user.userId : "";
    const curRound = arena.roundNumber;
    const realEntries = remoteLiveBets
      .filter((b) => b.roundNumber === curRound)
      .map((b) => ({
        id: b.id || b._docId,
        playerName: b.playerName,
        betAmount: b.betAmount,
        targetCashout: b.autoCashoutTarget || 999.0,
        cashedOutAt: b.cashedOutAt && b.cashedOutAt > 0 ? b.cashedOutAt : null,
        payoutAmount: b.payoutAmount || 0,
        isCurrentUser: b.userId === currentUserId,
        isBot: false,
      }));

    if (user) {
      [1, 2].forEach((idx) => {
        const slot = arena.slots[idx];
        const forCurrent =
          (slot.status === "QUEUED_NEXT_ROUND" ||
            slot.status === "ACTIVE_IN_FLIGHT" ||
            slot.status === "CASHED_OUT") &&
          (slot.queuedForRoundNumber === curRound ||
            (slot.queuedForRoundNumber === 0 && slot.status === "ACTIVE_IN_FLIGHT"));
        if (forCurrent) {
          const docId = `${curRound}_${user.userId}_${idx}`;
          if (!realEntries.some((m) => m.id === docId)) {
            realEntries.push({
              id: docId,
              playerName: `${user.displayName} (S${idx})`,
              betAmount: slot.betAmount,
              targetCashout: slot.autoCashoutEnabled ? slot.autoCashoutTarget : 999.0,
              cashedOutAt: slot.status === "CASHED_OUT" ? slot.cashedOutMultiplier : null,
              payoutAmount: slot.status === "CASHED_OUT" ? slot.payoutAmount : 0,
              isCurrentUser: true,
              isBot: false,
            });
          }
        }
      });
    }

    const bots = getOrBuildBotPlayers(curRound, arena.currentSeedHash);
    const merged = [...realEntries, ...bots].sort((a, b) => {
      if (a.isCurrentUser !== b.isCurrentUser) return a.isCurrentUser ? -1 : 1;
      if (a.isBot !== b.isBot) return a.isBot ? 1 : -1;
      return b.betAmount - a.betAmount;
    });

    arena.livePlayers = merged;
    if (arena.phase === "FLYING") {
      recomputeRealUserPoolMetrics();
    }
    if (currentRoute === "game") {
      renderLivePlayers();
    }
  }

  function showFlightNotification(title, subtitle, isWin) {
    const box = document.getElementById("flight-notification");
    document.getElementById("flight-notif-title").textContent = title;
    document.getElementById("flight-notif-sub").textContent = subtitle;
    box.classList.toggle("loss", !isWin);
    box.classList.remove("hidden");
  }

  function hideFlightNotification() {
    document.getElementById("flight-notification").classList.add("hidden");
  }

  function placeBetInSlot(slotIndex) {
    const user = getCurrentUser();
    if (!user) return;
    if (user.accountStatus === "SUSPENDED") {
      showToast("Account is suspended by admin.", "error");
      return;
    }
    const settings = getSettings();
    const slot = arena.slots[slotIndex];
    if (slot.betAmount < settings.minBet || slot.betAmount > settings.maxBet) {
      showToast(`Bet must be between ${formatCredits(settings.minBet)} and ${formatCredits(settings.maxBet)}`, "error");
      return;
    }
    if (user.virtualBalance <= 0 || user.virtualBalance < slot.betAmount) {
      showToast("Insufficient balance. Submit a Deposit request with TrxID in Wallet or contact Admin.", "error");
      return;
    }

    const targetRound = arena.phase === "WAITING" ? arena.roundNumber : arena.roundNumber + 1;
    const betId = `${targetRound}_${user.userId}_${slotIndex}`;
    const autoTarget = slot.autoCashoutEnabled ? slot.autoCashoutTarget : 999.0;

    const updatedUser = updateCurrentUser((u) => ({
      ...u,
      virtualBalance: u.virtualBalance - slot.betAmount,
      totalBetsCount: u.totalBetsCount + 1,
      totalWagered: u.totalWagered + slot.betAmount,
      lastActiveAt: Date.now(),
      updatedAt: Date.now(),
    }));

    slot.status = "QUEUED_NEXT_ROUND";
    slot.cashedOutMultiplier = 0;
    slot.payoutAmount = 0;
    slot.queuedForRoundNumber = targetRound;

    if (updatedUser) {
      syncUserToCloud(updatedUser, ["virtualBalance", "totalBetsCount", "totalWagered", "lastActiveAt", "updatedAt"]).catch(() => {});
      const liveBetDoc = {
        id: betId,
        roundNumber: targetRound,
        userId: user.userId,
        playerName: `${user.displayName} (S${slotIndex})`,
        slotIndex,
        betAmount: slot.betAmount,
        autoCashoutTarget: autoTarget,
        cashedOutAt: null,
        payoutAmount: 0,
        createdAt: Date.now(),
      };
      fsSetDoc(`live_bets/${betId}`, liveBetDoc)
        .then(() => {
          if (broadcast) broadcast.postMessage({ type: "BETS_REFRESH" });
        })
        .catch(() => {});
    }

    rebuildLivePlayers();
    renderGameHeaderAndSlots();
  }

  function cancelQueuedBet(slotIndex) {
    const slot = arena.slots[slotIndex];
    const user = getCurrentUser();
    if (slot.status !== "QUEUED_NEXT_ROUND" || !user) return;
    const queuedRound = slot.queuedForRoundNumber > 0 ? slot.queuedForRoundNumber : arena.roundNumber;
    if (arena.phase === "FLYING" && queuedRound <= arena.roundNumber) return;
    const betId = `${queuedRound}_${user.userId}_${slotIndex}`;

    const updatedUser = updateCurrentUser((u) => ({
      ...u,
      virtualBalance: u.virtualBalance + slot.betAmount,
      totalBetsCount: Math.max(0, u.totalBetsCount - 1),
      totalWagered: Math.max(0, u.totalWagered - slot.betAmount),
      updatedAt: Date.now(),
    }));

    slot.status = "IDLE";
    slot.cashedOutMultiplier = 0;
    slot.payoutAmount = 0;
    slot.queuedForRoundNumber = 0;

    if (updatedUser) {
      syncUserToCloud(updatedUser, ["virtualBalance", "totalBetsCount", "totalWagered", "updatedAt"]).catch(() => {});
      fsDeleteDoc(`live_bets/${betId}`)
        .then(() => {
          if (broadcast) broadcast.postMessage({ type: "BETS_REFRESH" });
        })
        .catch(() => {});
    }

    rebuildLivePlayers();
    renderGameHeaderAndSlots();
  }

  function hasOtherRealUncashedBets(roundNum, excludedBetId, excludedSlotIndex) {
    const localOther =
      (excludedSlotIndex !== 1 && arena.slots[1].status === "ACTIVE_IN_FLIGHT") ||
      (excludedSlotIndex !== 2 && arena.slots[2].status === "ACTIVE_IN_FLIGHT");
    if (localOther) return true;
    return remoteLiveBets.some((b) => b.roundNumber === roundNum && b.id !== excludedBetId && !b.cashedOutAt);
  }

  function hasAnyRealUncashedBets() {
    if (arena.slots[1].status === "ACTIVE_IN_FLIGHT" || arena.slots[2].status === "ACTIVE_IN_FLIGHT") {
      return true;
    }
    return remoteLiveBets.some((b) => b.roundNumber === arena.roundNumber && !b.cashedOutAt);
  }

  function cashOutSlot(slotIndex, overrideMult = null) {
    if (arena.phase !== "FLYING") return;
    const slot = arena.slots[slotIndex];
    if (slot.status !== "ACTIVE_IN_FLIGHT") return;

    const roundNum = slot.queuedForRoundNumber > 0 ? slot.queuedForRoundNumber : arena.roundNumber;
    const userObj = getCurrentUser();
    const betIdPreview = userObj ? `${roundNum}_${userObj.userId}_${slotIndex}` : "";

    const rawMult = overrideMult ?? arena.currentMultiplier;
    const multiplier = Math.max(1.0, Math.round(rawMult * 100) / 100);
    const payout = Math.round(slot.betAmount * multiplier);
    const alreadyPaidReal = arena.livePlayers
      .filter((p) => !p.isBot)
      .reduce((sum, p) => sum + p.payoutAmount, 0);
    const otherRealUncashed = hasOtherRealUncashedBets(roundNum, betIdPreview, slotIndex);

    if (
      arena.currentRoundDistinctRealPlayers >= 2 &&
      arena.currentRoundPoolSize > 0 &&
      alreadyPaidReal > 0 &&
      alreadyPaidReal + payout > arena.currentRoundPayoutCap
    ) {
      arena.poolCapForcedCrash = true;
      return;
    }

    const profit = payout - slot.betAmount;
    const user = updateCurrentUser((u) => ({
      ...u,
      virtualBalance: Math.min(1000000000, u.virtualBalance + payout),
      totalWinsCount: u.totalWinsCount + 1,
      totalWon: u.totalWon + payout,
      lastActiveAt: Date.now(),
      updatedAt: Date.now(),
    }));
    if (!user) return;

    const betId = `${roundNum}_${user.userId}_${slotIndex}`;

    slot.status = "CASHED_OUT";
    slot.cashedOutMultiplier = multiplier;
    slot.payoutAmount = payout;

    arena.livePlayers = arena.livePlayers.map((entry) =>
      entry.id === betId ? { ...entry, cashedOutAt: multiplier, payoutAmount: payout } : entry
    );

    if (
      otherRealUncashed &&
      arena.currentRoundDistinctRealPlayers >= 2 &&
      arena.currentRoundPoolSize > 0 &&
      alreadyPaidReal + payout >= arena.currentRoundPayoutCap
    ) {
      arena.poolCapForcedCrash = true;
    }

    const now = Date.now();
    const betRecord = {
      id: now * 10 + slotIndex,
      userId: user.userId,
      roundNumber: roundNum,
      slotIndex,
      betAmount: slot.betAmount,
      autoBet: slot.autoMode,
      autoCashoutTarget: slot.autoCashoutEnabled ? slot.autoCashoutTarget : 0,
      cashoutMultiplier: multiplier,
      crashMultiplier: arena.crashPoint,
      payoutAmount: payout,
      netProfit: profit,
      outcome: "WON",
      createdAt: now,
    };
    const bets = getBets();
    bets.unshift(betRecord);
    saveBets(bets);

    syncUserToCloud(user, ["virtualBalance", "totalWinsCount", "totalWon", "lastActiveAt", "updatedAt"]).catch(() => {});
    fsSetDoc(`live_bets/${betId}`, { cashedOutAt: multiplier, payoutAmount: payout }, {
      mergeFields: ["cashedOutAt", "payoutAmount"],
    }).catch(() => {});
    fsSetDoc(`bets/${betRecord.id}`, betRecord).catch(() => {});

    showFlightNotification(
      `Cashed Out Slot ${slotIndex} @ ${formatMultiplier(multiplier)}`,
      `+${formatCredits(payout)} won (Net +${formatCredits(profit)})`,
      true
    );
    renderGameHeaderAndSlots();
    renderLivePlayers();
  }

  function handleSlotAction(slotIndex) {
    const slot = arena.slots[slotIndex];
    if (slot.status === "IDLE" || slot.status === "CASHED_OUT" || slot.status === "LOST") {
      placeBetInSlot(slotIndex);
    } else if (
      slot.status === "QUEUED_NEXT_ROUND" &&
      (arena.phase !== "FLYING" || slot.queuedForRoundNumber > arena.roundNumber)
    ) {
      cancelQueuedBet(slotIndex);
    } else if (slot.status === "ACTIVE_IN_FLIGHT" && arena.phase === "FLYING") {
      cashOutSlot(slotIndex);
    }
  }

  function canAttemptTransition(key) {
    const now = performance.now();
    if (lastTransitionKey === key && now - lastTransitionAt < 1500) {
      return false;
    }
    lastTransitionKey = key;
    lastTransitionAt = now;
    return true;
  }

  function enterWaitingPhase(roundNum, crashPoint, seedHash) {
    hadRealBetsInRound = false;
    botExtensionPendingUntil = 0;
    arena.phase = "WAITING";
    arena.roundNumber = roundNum;
    arena.countdownSeconds = WAITING_DURATION_SEC;
    arena.currentMultiplier = 1.0;
    arena.crashPoint = crashPoint;
    arena.flightElapsedSec = 0;
    arena.currentSeedHash = seedHash || "";
    hideFlightNotification();

    [1, 2].forEach((idx) => {
      const s = arena.slots[idx];
      if (s.status === "CASHED_OUT" || s.status === "LOST") {
        s.status = "IDLE";
        s.cashedOutMultiplier = 0;
        s.payoutAmount = 0;
        s.queuedForRoundNumber = 0;
      }
    });

    rebuildLivePlayers();

    [1, 2].forEach((idx) => {
      if (arena.slots[idx].autoMode && arena.slots[idx].status === "IDLE") {
        placeBetInSlot(idx);
      }
    });

    if (currentRoute === "game") {
      renderGameStageHud();
      renderGameHeaderAndSlots();
      renderRoundHistoryStrip();
      renderLivePlayers();
    }
  }

  function enterFlyingPhase(roundNum, crashPoint, seedHash) {
    arena.phase = "FLYING";
    arena.roundNumber = roundNum;
    arena.currentMultiplier = 1.0;
    arena.crashPoint = crashPoint;
    arena.flightElapsedSec = 0;
    arena.currentSeedHash = seedHash || "";
    hideFlightNotification();

    [1, 2].forEach((idx) => {
      const s = arena.slots[idx];
      if (s.status === "QUEUED_NEXT_ROUND" && (s.queuedForRoundNumber === 0 || s.queuedForRoundNumber <= roundNum)) {
        s.status = "ACTIVE_IN_FLIGHT";
        s.queuedForRoundNumber = roundNum;
      }
    });

    recomputeRealUserPoolMetrics();

    if (currentRoute === "game") {
      renderGameHeaderAndSlots();
    }
  }

  function enterCrashedPhase(roundNum, finalMultiplier, seedHash) {
    arena.phase = "CRASHED";
    arena.roundNumber = roundNum;
    arena.currentMultiplier = finalMultiplier;
    arena.crashPoint = finalMultiplier;

    let lossSum = 0;
    const user = getCurrentUser();
    const bets = getBets();
    const now = Date.now();

    [1, 2].forEach((idx) => {
      const s = arena.slots[idx];
      if (s.status === "ACTIVE_IN_FLIGHT") {
        s.status = "LOST";
        lossSum += s.betAmount;
        if (user) {
          const betRec = {
            id: now * 10 + idx,
            userId: user.userId,
            roundNumber: roundNum,
            slotIndex: idx,
            betAmount: s.betAmount,
            autoBet: s.autoMode,
            autoCashoutTarget: s.autoCashoutEnabled ? s.autoCashoutTarget : 0,
            cashoutMultiplier: 0,
            crashMultiplier: finalMultiplier,
            payoutAmount: 0,
            netProfit: -s.betAmount,
            outcome: "LOST",
            createdAt: now,
          };
          bets.unshift(betRec);
          fsSetDoc(`bets/${betRec.id}`, betRec).catch(() => {});
        }
      }
    });
    if (lossSum > 0) {
      saveBets(bets);
      showFlightNotification(
        `Flew Away @ ${formatMultiplier(finalMultiplier)}`,
        `Lost ${formatCredits(lossSum)} this flight`,
        false
      );
    }

    if (!arena.recentRounds.some((r) => r.roundNumber === roundNum)) {
      arena.recentRounds = [
        {
          roundNumber: roundNum,
          crashMultiplier: finalMultiplier,
          seedHash: seedHash || arena.currentSeedHash,
        },
        ...arena.recentRounds,
      ].slice(0, 24);
    }

    if (currentRoute === "game") {
      renderRoundHistoryStrip();
      renderGameHeaderAndSlots();
      renderLivePlayers();
    }
  }

  function startFlightLoop() {
    if (flightLoopHandle) return;

    function checkAutoCashoutsAndPoolCap(displayMult) {
      [1, 2].forEach((idx) => {
        const s = arena.slots[idx];
        if (s.status === "ACTIVE_IN_FLIGHT" && s.autoCashoutEnabled && arena.currentMultiplier >= s.autoCashoutTarget) {
          cashOutSlot(idx, s.autoCashoutTarget);
        }
      });

      const anyRealActive = hasAnyRealUncashedBets();
      if (!anyRealActive) {
        arena.poolCapForcedCrash = false;
        return null;
      }
      if (arena.poolCapForcedCrash) return arena.currentMultiplier;

      if (arena.currentRoundDistinctRealPlayers >= 2 && arena.currentRoundPoolSize > 0) {
        const paidRealNow = arena.livePlayers
          .filter((p) => !p.isBot)
          .reduce((s, p) => s + p.payoutAmount, 0);
        const activeUserStake =
          (arena.slots[1].status === "ACTIVE_IN_FLIGHT" ? arena.slots[1].betAmount : 0) +
          (arena.slots[2].status === "ACTIVE_IN_FLIGHT" ? arena.slots[2].betAmount : 0);
        if (
          paidRealNow > 0 &&
          (paidRealNow >= arena.currentRoundPayoutCap ||
            (activeUserStake > 0 && paidRealNow + Math.round(activeUserStake * displayMult) > arena.currentRoundPayoutCap))
        ) {
          return displayMult;
        }
      }
      return null;
    }

    function tick() {
      if (getSession().type !== "player") {
        flightLoopHandle = null;
        return;
      }

      const settings = getSettings();
      const snap = computeScheduledArenaAt(serverNowMs(), settings);
      arena.recentRounds = snap.completedHistory;

      if (snap.phase === "WAITING") {
        if (resetHandledRound !== snap.roundNumber) {
          resetHandledRound = snap.roundNumber;
          fetchedLiveBetsRound = -1;
          enterWaitingPhase(snap.roundNumber, snap.crashPoint, snap.seedHash);
        }
        arena.countdownSeconds = snap.countdownSeconds;
      } else if (snap.phase === "FLYING") {
        if (takeoffHandledRound !== snap.roundNumber) {
          takeoffHandledRound = snap.roundNumber;
          enterFlyingPhase(snap.roundNumber, snap.crashPoint, snap.seedHash);
          const hasUserBetInRound =
            arena.slots[1].status === "ACTIVE_IN_FLIGHT" || arena.slots[2].status === "ACTIVE_IN_FLIGHT";
          if (hasUserBetInRound) {
            fetchCurrentRoundLiveBets(snap.roundNumber);
          }
        }
        arena.flightElapsedSec = snap.flightElapsedSec;
        arena.currentMultiplier = snap.currentMultiplier;
        updateBotCashoutsForMultiplier(snap.roundNumber, snap.seedHash, snap.currentMultiplier);
        checkAutoCashoutsAndPoolCap(snap.currentMultiplier);
      } else {
        if (crashSettledRound !== snap.roundNumber) {
          crashSettledRound = snap.roundNumber;
          enterCrashedPhase(snap.roundNumber, snap.crashPoint, snap.seedHash);
          const hadAnyBetInRound =
            arena.slots[1].status === "CASHED_OUT" ||
            arena.slots[1].status === "LOST" ||
            arena.slots[2].status === "CASHED_OUT" ||
            arena.slots[2].status === "LOST";
          if (hadAnyBetInRound) {
            const realPlayers = arena.livePlayers.filter((p) => !p.isBot);
            const user = getCurrentUser();
            const roundRecord = {
              id: snap.roundNumber,
              createdByUserId: user ? user.userId : "web",
              roundNumber: snap.roundNumber,
              crashMultiplier: snap.crashPoint,
              serverSeedHash: snap.seedHash,
              totalPlayers: realPlayers.length,
              totalBetVolume: realPlayers.reduce((s, p) => s + (p.betAmount || 0), 0),
              totalPayoutVolume: realPlayers.reduce((s, p) => s + (p.payoutAmount || 0), 0),
              createdAt: serverNowMs(),
            };
            fsSetDoc(`rounds/${snap.roundNumber}`, roundRecord).catch(() => {});
          }
        }
      }

      if (currentRoute === "game") {
        drawFlightCanvas();
        renderGameStageHud();
        updateActiveCashoutButtons();
      }
      flightLoopHandle = requestAnimationFrame(tick);
    }

    flightLoopHandle = requestAnimationFrame(tick);
  }

  function stopFlightLoop() {
    if (flightLoopHandle) {
      cancelAnimationFrame(flightLoopHandle);
      flightLoopHandle = null;
    }
  }

  function drawFlightCanvas() {
    const canvas = document.getElementById("flight-canvas");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    ctx.strokeStyle = "rgba(165, 156, 192, 0.08)";
    ctx.lineWidth = 1;
    for (let x = 0; x < w; x += 64) {
      ctx.beginPath();
      ctx.moveTo(x, 0);
      ctx.lineTo(x, h);
      ctx.stroke();
    }
    for (let y = 0; y < h; y += 54) {
      ctx.beginPath();
      ctx.moveTo(0, y);
      ctx.lineTo(w, y);
      ctx.stroke();
    }

    if (arena.phase === "WAITING") return;

    const progress = Math.min(1, arena.flightElapsedSec / 9.5);
    const startX = 48;
    const startY = h - 34;
    const endX = startX + (w - 130) * progress;
    const endY = startY - (h - 90) * Math.pow(progress, 0.78);

    const cpX = startX + (endX - startX) * 0.58;
    const cpY = startY - (startY - endY) * 0.14;

    const grad = ctx.createLinearGradient(0, endY, 0, startY);
    if (arena.phase === "CRASHED") {
      grad.addColorStop(0, "rgba(239, 68, 68, 0.32)");
      grad.addColorStop(1, "rgba(239, 68, 68, 0.02)");
    } else {
      grad.addColorStop(0, "rgba(229, 25, 55, 0.36)");
      grad.addColorStop(1, "rgba(229, 25, 55, 0.02)");
    }
    ctx.beginPath();
    ctx.moveTo(startX, startY);
    ctx.quadraticCurveTo(cpX, cpY, endX, endY);
    ctx.lineTo(endX, startY);
    ctx.closePath();
    ctx.fillStyle = grad;
    ctx.fill();

    ctx.beginPath();
    ctx.moveTo(startX, startY);
    ctx.quadraticCurveTo(cpX, cpY, endX, endY);
    ctx.strokeStyle = arena.phase === "CRASHED" ? "#ef4444" : "#ff3352";
    ctx.lineWidth = 4;
    ctx.stroke();

    if (arena.phase === "FLYING") {
      ctx.save();
      ctx.translate(endX, endY);
      ctx.rotate(-0.28);
      ctx.fillStyle = "#ff3352";
      ctx.beginPath();
      ctx.moveTo(18, 0);
      ctx.lineTo(-12, -10);
      ctx.lineTo(-6, 0);
      ctx.lineTo(-12, 10);
      ctx.closePath();
      ctx.fill();
      ctx.restore();
    }
  }

  function renderGameStageHud() {
    document.getElementById("round-badge").textContent = `Round #${arena.roundNumber}`;
    document.getElementById("seed-badge").textContent = `Seed: ${arena.currentSeedHash || "--------"}`;
    const pill = document.getElementById("phase-status-pill");
    const multEl = document.getElementById("multiplier-readout");
    const track = document.getElementById("countdown-track");
    const fill = document.getElementById("countdown-fill");

    pill.classList.remove("flying", "crashed");
    multEl.classList.remove("crashed");

    if (arena.phase === "WAITING") {
      pill.textContent = "WAITING FOR NEXT ROUND";
      multEl.textContent = `${arena.countdownSeconds.toFixed(1)}s`;
      track.classList.remove("hidden");
      fill.style.width = `${Math.max(0, Math.min(100, (arena.countdownSeconds / 4.8) * 100))}%`;
    } else if (arena.phase === "FLYING") {
      pill.textContent = "IN FLIGHT";
      pill.classList.add("flying");
      multEl.textContent = formatMultiplier(arena.currentMultiplier);
      track.classList.add("hidden");
    } else {
      pill.textContent = "FLEW AWAY!";
      pill.classList.add("crashed");
      multEl.textContent = formatMultiplier(arena.currentMultiplier);
      multEl.classList.add("crashed");
      track.classList.add("hidden");
    }
  }

  function updateActiveCashoutButtons() {
    [1, 2].forEach((idx) => {
      const slot = arena.slots[idx];
      if (slot.status === "ACTIVE_IN_FLIGHT" && arena.phase === "FLYING") {
        const btn = document.getElementById(`slot-action-${idx}`);
        const sub = btn.querySelector(".action-sub");
        sub.textContent = formatCredits(Math.round(slot.betAmount * arena.currentMultiplier));
      }
    });
  }

  function renderGameHeaderAndSlots() {
    const user = getCurrentUser();
    document.getElementById("header-balance-text").textContent = formatCredits(user ? user.virtualBalance : 0);

    [1, 2].forEach((idx) => {
      const slot = arena.slots[idx];
      const input = document.getElementById(`slot-amount-${idx}`);
      if (document.activeElement !== input) {
        input.value = slot.betAmount;
      }

      const btn = document.getElementById(`slot-action-${idx}`);
      const label = btn.querySelector(".action-label");
      const sub = btn.querySelector(".action-sub");
      btn.classList.remove("btn-green", "btn-red", "btn-gold");
      btn.disabled = false;

      if (slot.status === "QUEUED_NEXT_ROUND") {
        btn.classList.add("btn-red");
        label.textContent = "CANCEL";
        const isQueuedNext = arena.phase === "FLYING" && slot.queuedForRoundNumber > arena.roundNumber;
        sub.textContent = isQueuedNext ? `${formatCredits(slot.betAmount)} • Next` : formatCredits(slot.betAmount);
        btn.disabled = arena.phase === "FLYING" && slot.queuedForRoundNumber <= arena.roundNumber;
      } else if (slot.status === "ACTIVE_IN_FLIGHT") {
        if (arena.phase === "FLYING") {
          btn.classList.add("btn-gold");
          label.textContent = "CASH OUT";
          sub.textContent = formatCredits(Math.round(slot.betAmount * arena.currentMultiplier));
        } else {
          btn.classList.add("btn-red");
          label.textContent = "FLYING";
          sub.textContent = formatCredits(slot.betAmount);
          btn.disabled = true;
        }
      } else {
        btn.classList.add("btn-green");
        label.textContent = "BET";
        sub.textContent = formatCredits(slot.betAmount);
      }
    });
  }

  function badgeClassForMultiplier(m) {
    if (m >= 10) return "mult-gold";
    if (m >= 2) return "mult-purple";
    return "mult-blue";
  }

  function renderRoundHistoryStrip() {
    const strip = document.getElementById("round-history-strip");
    if (arena.recentRounds.length === 0) {
      strip.innerHTML = `<span class="subtext">Waiting for live round...</span>`;
      return;
    }
    strip.innerHTML = arena.recentRounds
      .slice(0, 20)
      .map(
        (r) =>
          `<span class="mult-badge mono ${badgeClassForMultiplier(r.crashMultiplier)}">${escapeHtml(
            formatMultiplier(r.crashMultiplier)
          )}</span>`
      )
      .join("");
  }

  function renderLivePlayers() {
    const pool = arena.livePlayers.reduce((s, p) => s + p.betAmount, 0);
    document.getElementById("live-players-title").textContent = `Live Players (${arena.livePlayers.length})`;
    document.getElementById("live-pool-text").textContent = `Pool ${formatCredits(pool)}`;

    const container = document.getElementById("live-players-list");
    if (arena.livePlayers.length === 0) {
      container.innerHTML = `<p class="subtext" style="padding: 10px 0;">Waiting for live bets in this round...</p>`;
      return;
    }
    container.innerHTML = arena.livePlayers
      .map((entry) => {
        const won = entry.cashedOutAt != null;
        const rowCls = won ? "won" : entry.isCurrentUser ? "you" : "";
        return `
          <div class="live-player-row ${rowCls}">
            <span>${escapeHtml(entry.playerName)}</span>
            <span class="mono">${escapeHtml(formatCredits(entry.betAmount))}</span>
            <span class="mono ${won ? "text-green" : "subtext"}">${won ? escapeHtml(formatMultiplier(entry.cashedOutAt)) : "-"}</span>
            <span class="mono ${won ? "text-green" : "subtext"}">${won ? escapeHtml(formatCredits(entry.payoutAmount)) : "-"}</span>
          </div>
        `;
      })
      .join("");
  }

  // --- Wallet Screen ---
  function renderWalletScreen() {
    const user = getCurrentUser();
    if (!user) return;
    const settings = getSettings();
    const txs = getTransactions().filter((t) => t.userId === user.userId);
    const pendingDep = txs
      .filter((t) => t.type === "DEPOSIT" && t.status === "PENDING")
      .reduce((s, t) => s + t.amount, 0);
    const pendingWith = txs
      .filter((t) => t.type === "WITHDRAWAL" && t.status === "PENDING")
      .reduce((s, t) => s + t.amount, 0);

    document.getElementById("wallet-balance-value").textContent = formatCredits(user.virtualBalance);
    document.getElementById("wallet-pending-dep").textContent = formatCredits(pendingDep);
    document.getElementById("wallet-pending-with").textContent = formatCredits(pendingWith);

    const isDeposit = walletTab === "DEPOSIT";
    document.getElementById("wallet-tab-deposit").classList.toggle("active", isDeposit);
    document.getElementById("wallet-tab-withdraw").classList.toggle("active", !isDeposit);
    document.getElementById("wallet-channel-label").textContent = isDeposit
      ? "Select Deposit Channel (bKash / Nagad)"
      : "Select Withdraw Channel (bKash / Nagad)";
    document.getElementById("wallet-account-label").textContent = isDeposit
      ? `Sender ${selectedChannel} Number`
      : `Your ${selectedChannel} Number`;
    document.getElementById("wallet-trx-group").classList.toggle("hidden", !isDeposit);

    const submitBtn = document.getElementById("wallet-submit-btn");
    submitBtn.textContent = isDeposit ? "Submit Deposit Request" : "Submit Withdraw Request";
    submitBtn.classList.toggle("btn-green", isDeposit);
    submitBtn.classList.toggle("btn-red", !isDeposit);

    const adminBox = document.getElementById("admin-number-box");
    const targetNum = selectedChannel === "bKash" ? settings.bkashNumber : selectedChannel === "Nagad" ? settings.nagadNumber : "";
    if (isDeposit && (selectedChannel === "bKash" || selectedChannel === "Nagad")) {
      adminBox.classList.remove("hidden");
      document.getElementById("admin-channel-label").textContent = `Admin ${selectedChannel} Number`;
      document.getElementById("admin-channel-number").textContent = targetNum || "Not set by Admin";
    } else {
      adminBox.classList.add("hidden");
    }

    const accountInput = document.getElementById("wallet-account");
    if (!accountInput.value) accountInput.value = user.phoneNumber;

    const list = document.getElementById("wallet-tx-list");
    if (txs.length === 0) {
      list.innerHTML = `<p class="subtext">No deposit or withdrawal requests yet.</p>`;
      return;
    }
    list.innerHTML = txs
      .map((tx) => {
        const statusCls = tx.status === "APPROVED" ? "approved" : tx.status === "REJECTED" ? "rejected" : "";
        return `
          <div class="item-card">
            <div class="item-row-between">
              <strong>${escapeHtml(tx.type)} • ${escapeHtml(tx.method)}</strong>
              <span class="status-tag ${statusCls}">${escapeHtml(tx.status)}</span>
            </div>
            <div class="item-row-between">
              <span class="mono text-bold">${escapeHtml(formatCredits(tx.amount))}</span>
              <span class="subtext">${escapeHtml(formatDate(tx.createdAt))}</span>
            </div>
            ${tx.accountNumber ? `<span class="subtext mono">Number: ${escapeHtml(tx.accountNumber)}</span>` : ""}
            ${tx.transactionId ? `<span class="subtext mono">TrxID: ${escapeHtml(tx.transactionId)}</span>` : ""}
            ${tx.adminNote ? `<span class="subtext">Admin: ${escapeHtml(tx.adminNote)}</span>` : ""}
          </div>
        `;
      })
      .join("");
  }

  async function handleWalletSubmit(e) {
    e.preventDefault();
    if (walletSubmitInFlight) return;
    const user = getCurrentUser();
    if (!user) return;
    const amount = Number(document.getElementById("wallet-amount").value);
    const rawAccount = document.getElementById("wallet-account").value.trim();
    const cleanAcc = normalizePhoneNumber(rawAccount);
    const trxId = document.getElementById("wallet-trx").value.trim().slice(0, 40);
    const note = document.getElementById("wallet-note").value.trim().slice(0, 200);

    if (!Number.isFinite(amount) || amount < 100 || amount > 10000000) {
      showToast("Enter a valid amount between 100 and 10,000,000.", "error");
      return;
    }
    if (walletTab === "WITHDRAWAL" && amount > user.virtualBalance) {
      showToast("Withdrawal amount exceeds available balance.", "error");
      return;
    }
    if ((selectedChannel === "bKash" || selectedChannel === "Nagad") && (cleanAcc.length < 6 || cleanAcc.length > 16)) {
      showToast(`Enter a valid ${selectedChannel} number (6–16 digits).`, "error");
      return;
    }
    if (walletTab === "DEPOSIT" && trxId.length < 4) {
      showToast(`Enter your ${selectedChannel} Transaction ID (min 4 characters).`, "error");
      return;
    }

    const now = Date.now();
    const txIdNum = now * 100 + Math.floor(Math.random() * 100);
    const tx = {
      id: txIdNum,
      userId: user.userId,
      userName: user.displayName,
      type: walletTab,
      amount: Math.round(amount),
      method: selectedChannel,
      accountNumber: cleanAcc || rawAccount,
      transactionId: walletTab === "DEPOSIT" ? trxId : "",
      referenceNote: note || (walletTab === "DEPOSIT" ? `${selectedChannel} deposit` : `${selectedChannel} withdrawal`),
      status: "PENDING",
      adminNote: null,
      createdAt: now,
      updatedAt: now,
    };

    const submitBtn = document.getElementById("wallet-submit-btn");
    const prevBtnText = submitBtn.textContent;
    walletSubmitInFlight = true;
    submitBtn.disabled = true;
    submitBtn.textContent = "Submitting...";

    let cloudSaved = false;
    let lastErr = null;
    try {
      for (let attempt = 0; attempt < 2; attempt++) {
        try {
          await fsSetDoc(`wallet_transactions/${tx.id}`, tx, {}, 12000);
          cloudSaved = true;
          break;
        } catch (err) {
          lastErr = err;
        }
      }
      if (!cloudSaved) {
        showToast(
          formatCloudError(lastErr, "Slow or unstable internet: request could not reach Admin. Please try again."),
          "error"
        );
        return;
      }

      const txs = getTransactions().filter((t) => String(t.id) !== String(tx.id));
      txs.unshift(tx);
      saveTransactions(txs);

      document.getElementById("wallet-trx").value = "";
      document.getElementById("wallet-note").value = "";
      showToast(
        walletTab === "DEPOSIT"
          ? `Deposit request via ${selectedChannel} (TrxID: ${trxId}) submitted.`
          : `Withdrawal request to ${selectedChannel} submitted.`,
        "success"
      );
      renderWalletScreen();
    } finally {
      walletSubmitInFlight = false;
      submitBtn.disabled = false;
      submitBtn.textContent = prevBtnText;
    }
  }

  // --- Profile & History Screen ---
  async function renderProfileScreen() {
    const user = getCurrentUser();
    if (!user) return;
    document.getElementById("profile-display-name").textContent = user.displayName;
    document.getElementById("profile-phone").textContent = user.phoneNumber;
    document.getElementById("profile-name-input").value = user.displayName;
    document.getElementById("stat-total-bets").textContent = String(user.totalBetsCount);
    const winRate = user.totalBetsCount > 0 ? ((user.totalWinsCount / user.totalBetsCount) * 100).toFixed(1) : "0.0";
    document.getElementById("stat-win-rate").textContent = `${winRate}%`;
    document.getElementById("stat-wagered").textContent = formatCredits(user.totalWagered);
    const net = user.totalWon - user.totalWagered;
    const netEl = document.getElementById("stat-net-profit");
    netEl.textContent = formatSignedCredits(net);
    netEl.className = `mono ${net >= 0 ? "text-green" : "text-red"}`;

    document.getElementById("history-tab-bets").classList.toggle("active", profileHistoryTab === "BETS");
    document.getElementById("history-tab-rounds").classList.toggle("active", profileHistoryTab === "ROUNDS");

    if (profileHistoryTab === "BETS") {
      try {
        const remoteBets = await fsRunEqualityQuery("bets", "userId", user.userId);
        if (remoteBets.length > 0) {
          const others = getBets().filter((b) => b.userId !== user.userId);
          saveBets([...remoteBets, ...others].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)));
        }
      } catch (_) {}
    } else {
      await syncGlobalRoundsFromCloud();
    }

    const list = document.getElementById("profile-history-list");
    if (profileHistoryTab === "BETS") {
      const bets = getBets().filter((b) => b.userId === user.userId);
      if (bets.length === 0) {
        list.innerHTML = `<p class="subtext">No bets recorded yet.</p>`;
        return;
      }
      list.innerHTML = bets
        .slice(0, 50)
        .map((b) => {
          const won = b.outcome === "WON";
          return `
            <div class="item-card">
              <div class="item-row-between">
                <strong>Round #${b.roundNumber} • Slot ${b.slotIndex}</strong>
                <span class="status-tag ${won ? "approved" : "rejected"}">${escapeHtml(b.outcome)}</span>
              </div>
              <div class="item-row-between">
                <span class="subtext">Bet ${escapeHtml(formatCredits(b.betAmount))} @ ${won ? escapeHtml(formatMultiplier(b.cashoutMultiplier)) : escapeHtml(formatMultiplier(b.crashMultiplier))}</span>
                <span class="mono ${won ? "text-green" : "text-red"}">${escapeHtml(formatSignedCredits(b.netProfit))}</span>
              </div>
            </div>
          `;
        })
        .join("");
    } else {
      const rounds = getRounds().sort((a, b) => (b.roundNumber || 0) - (a.roundNumber || 0));
      if (rounds.length === 0) {
        list.innerHTML = `<p class="subtext">No rounds completed yet.</p>`;
        return;
      }
      list.innerHTML = rounds
        .slice(0, 50)
        .map(
          (r) => `
          <div class="item-card">
            <div class="item-row-between">
              <strong>Round #${r.roundNumber}</strong>
              <span class="mult-badge mono ${badgeClassForMultiplier(r.crashMultiplier)}">${escapeHtml(
                formatMultiplier(r.crashMultiplier)
              )}</span>
            </div>
            <span class="subtext mono">Seed: ${escapeHtml(r.serverSeedHash)}</span>
          </div>
        `
        )
        .join("");
    }
  }

  async function handleProfileUpdate(e) {
    e.preventDefault();
    const name = document.getElementById("profile-name-input").value.trim();
    const pin = document.getElementById("profile-pin-input").value.trim();
    if (name.length < 2 || name.length > 40) {
      showToast("Display name must be 2 to 40 characters.", "error");
      return;
    }
    if (pin && !isValidSixDigitPin(pin)) {
      showToast("New password must be exactly 6 digits.", "error");
      return;
    }
    const newHash = pin ? await sha256Hex(pin) : null;
    const updated = updateCurrentUser((u) => ({
      ...u,
      displayName: name,
      passwordHash: newHash || u.passwordHash,
      updatedAt: Date.now(),
    }));
    if (updated) {
      try {
        await syncUserToCloud(updated, ["displayName", "passwordHash", "updatedAt"]);
      } catch (err) {
        showToast(formatCloudError(err, "Saved locally, but cloud sync failed."), "error");
        return;
      }
    }
    document.getElementById("profile-pin-input").value = "";
    showToast("Profile & password settings saved.", "success");
    renderProfileScreen();
  }

  // --- Admin Panel ---
  async function fetchAdminTransactionsOrdered() {
    try {
      return await fsListCollectionOrdered("wallet_transactions", "createdAt", 80, 9000);
    } catch (err) {
      if (err && (err.message === "QUOTA_EXCEEDED" || err.message === "PERMISSION_DENIED")) {
        throw err;
      }
      return await fsListCollection("wallet_transactions", 80, 9000);
    }
  }

  async function syncAdminRequestsOnly(options = {}) {
    if (adminPollInFlight) return;
    adminPollInFlight = true;
    const isBackground = Boolean(options.background);
    try {
      const txs = await fetchAdminTransactionsOrdered();
      if (txs) {
        adminSyncError = null;
        saveTransactions([...txs].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)));
      }
    } catch (err) {
      adminSyncError = formatCloudError(err, "Failed to refresh requests.");
    } finally {
      adminPollInFlight = false;
    }
    renderAdminPanel({ preserveFocusedInputs: isBackground });
  }

  async function syncAndRenderAdminPanel(options = {}) {
    if (adminPollInFlight) return;
    adminPollInFlight = true;
    const isBackground = Boolean(options.background);
    try {
      const [usersRes, txsRes, betsRes, roundsRes] = await Promise.allSettled([
        fsListCollection("users", 80, 9000),
        fetchAdminTransactionsOrdered(),
        fsListCollectionOrdered("bets", "createdAt", 60, 9000).catch(() => fsListCollection("bets", 60, 9000)),
        fsListCollectionOrdered("rounds", "roundNumber", 40, 9000).catch(() => fsListCollection("rounds", 40, 9000)),
      ]);
      if (usersRes.status === "fulfilled" && usersRes.value) {
        saveUsers(usersRes.value);
      }
      if (txsRes.status === "fulfilled" && txsRes.value) {
        const sortedTxs = [...txsRes.value].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
        saveTransactions(sortedTxs);
      }
      if (betsRes.status === "fulfilled" && betsRes.value) {
        saveBets([...betsRes.value].sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0)));
      }
      if (roundsRes.status === "fulfilled" && roundsRes.value) {
        saveRounds([...roundsRes.value].sort((a, b) => (b.roundNumber || 0) - (a.roundNumber || 0)));
      }
      const failedReason =
        (txsRes.status === "rejected" && txsRes.reason) ||
        (usersRes.status === "rejected" && usersRes.reason) ||
        null;
      adminSyncError = failedReason ? formatCloudError(failedReason, "Failed to sync Admin data.") : null;
      await syncSettingsFromCloud();
    } catch (err) {
      adminSyncError = formatCloudError(err, "Failed to sync Admin data.");
    } finally {
      adminPollInFlight = false;
    }
    renderAdminPanel({ preserveFocusedInputs: isBackground });
  }

  function renderAdminPanel(options = {}) {
    const users = getUsers();
    const txs = getTransactions();
    const bets = getBets();
    const rounds = getRounds();
    const settings = getSettings();
    const pendingTx = txs.filter((t) => t.status === "PENDING");

    document.getElementById("admin-subtitle").textContent = `${pendingTx.length} pending requests • ${bets.length} bets recorded`;
    document.querySelectorAll("#admin-tabs .filter-chip").forEach((chip) => {
      chip.classList.toggle("active", chip.dataset.adminTab === adminTab);
      if (chip.dataset.adminTab === "requests") {
        chip.textContent = pendingTx.length > 0 ? `Requests (${pendingTx.length})` : "Requests";
      }
    });

    const body = document.getElementById("admin-panel-body");
    if (
      options.preserveFocusedInputs &&
      (adminTab === "settings" ||
        (adminTab === "users" && document.activeElement && body.contains(document.activeElement)))
    ) {
      return;
    }

    const syncBannerHtml = adminSyncError
      ? `<div class="card" style="border: 1px solid #ef4444; background: rgba(239, 68, 68, 0.12); margin-bottom: 12px;">
          <strong class="text-red">Cloud Sync Alert</strong>
          <p class="subtext" style="margin: 6px 0 0; color: #f8fafc;">${escapeHtml(adminSyncError)}</p>
        </div>`
      : "";

    if (adminTab === "dashboard") {
      const activeUsers = users.filter((u) => u.accountStatus === "ACTIVE").length;
      const totalWagered = users.reduce((s, u) => s + (u.totalWagered || 0), 0);
      const totalWon = users.reduce((s, u) => s + (u.totalWon || 0), 0);
      const netHouse = totalWagered - totalWon;
      const winPct = totalWagered > 0 ? (totalWon / totalWagered) * 100 : 100 - settings.houseEdgePercent;

      body.innerHTML = syncBannerHtml + `
        <div class="stats-grid">
          <div class="card metric-box">
            <span class="subtext">Total Bets Placed</span>
            <strong class="mono text-gold">${escapeHtml(formatCredits(totalWagered))}</strong>
          </div>
          <div class="card metric-box">
            <span class="subtext">Total House Profit</span>
            <strong class="mono ${netHouse >= 0 ? "text-green" : "text-red"}">${escapeHtml(formatSignedCredits(netHouse))}</strong>
          </div>
          <div class="card metric-box">
            <span class="subtext">Total Users</span>
            <strong class="mono">${users.length}</strong>
          </div>
          <div class="card metric-box">
            <span class="subtext">Active Users</span>
            <strong class="mono text-green">${activeUsers}</strong>
          </div>
        </div>
        <div class="card">
          <h3>95% Win / 5% House Profit Monitor</h3>
          <p class="subtext">Target Payout: ${(100 - settings.houseEdgePercent).toFixed(1)}% • Actual Payout: ${winPct.toFixed(1)}% • Pending Requests: ${pendingTx.length}</p>
        </div>
      `;
    } else if (adminTab === "bets") {
      const filtered = bets.filter((b) => {
        if (adminBetFilter === "PROFIT") return b.betAmount - b.payoutAmount > 0;
        if (adminBetFilter === "WON") return b.outcome === "WON";
        return true;
      });
      body.innerHTML = syncBannerHtml + `
        <div class="admin-tabs">
          <button type="button" class="filter-chip ${adminBetFilter === "ALL" ? "active" : ""}" data-bet-filter="ALL">All (${bets.length})</button>
          <button type="button" class="filter-chip ${adminBetFilter === "PROFIT" ? "active" : ""}" data-bet-filter="PROFIT">House Profit</button>
          <button type="button" class="filter-chip ${adminBetFilter === "WON" ? "active" : ""}" data-bet-filter="WON">Player Won</button>
        </div>
        <div class="list-stack">
          ${
            filtered.length === 0
              ? `<p class="subtext">No bets match this filter.</p>`
              : filtered
                  .slice(0, 60)
                  .map(
                    (b) => `
                <div class="card item-card">
                  <div class="item-row-between">
                    <strong>Round #${b.roundNumber} • Slot ${b.slotIndex}</strong>
                    <span class="status-tag ${b.outcome === "WON" ? "approved" : "rejected"}">${escapeHtml(b.outcome)}</span>
                  </div>
                  <div class="item-row-between">
                    <span class="subtext">Bet ${escapeHtml(formatCredits(b.betAmount))} • Payout ${escapeHtml(formatCredits(b.payoutAmount))}</span>
                    <span class="mono ${b.betAmount - b.payoutAmount >= 0 ? "text-green" : "text-red"}">House: ${escapeHtml(
                      formatSignedCredits(b.betAmount - b.payoutAmount)
                    )}</span>
                  </div>
                </div>`
                  )
                  .join("")
          }
        </div>
      `;
      body.querySelectorAll("[data-bet-filter]").forEach((btn) => {
        btn.addEventListener("click", () => {
          adminBetFilter = btn.dataset.betFilter;
          renderAdminPanel();
        });
      });
    } else if (adminTab === "requests") {
      body.innerHTML =
        syncBannerHtml +
        (txs.length === 0
          ? `<div class="card"><p class="subtext">No deposit or withdrawal requests yet.</p></div>`
          : txs
              .map(
                (tx) => `
              <div class="card item-card">
                <div class="item-row-between">
                  <strong>${escapeHtml(tx.userName)} • ${escapeHtml(tx.type)} (${escapeHtml(tx.method)})</strong>
                  <span class="status-tag ${tx.status === "APPROVED" ? "approved" : tx.status === "REJECTED" ? "rejected" : ""}">${escapeHtml(tx.status)}</span>
                </div>
                <div class="item-row-between">
                  <span class="mono text-bold">${escapeHtml(formatCredits(tx.amount))}</span>
                  <span class="subtext">${escapeHtml(formatDate(tx.createdAt))}</span>
                </div>
                ${tx.accountNumber ? `<span class="subtext mono">Number: ${escapeHtml(tx.accountNumber)}</span>` : ""}
                ${tx.transactionId ? `<span class="subtext mono">TrxID: ${escapeHtml(tx.transactionId)}</span>` : ""}
                ${
                  tx.status === "PENDING"
                    ? `<div class="admin-actions-row">
                        <button type="button" class="btn btn-green" data-tx-approve="${tx.id}">Approve</button>
                        <button type="button" class="btn btn-red" data-tx-reject="${tx.id}">Reject</button>
                      </div>`
                    : ""
                }
              </div>`
              )
              .join(""));

      body.querySelectorAll("[data-tx-approve]").forEach((btn) => {
        btn.addEventListener("click", () => processAdminTx(btn.dataset.txApprove, true));
      });
      body.querySelectorAll("[data-tx-reject]").forEach((btn) => {
        btn.addEventListener("click", () => processAdminTx(btn.dataset.txReject, false));
      });
    } else if (adminTab === "users") {
      body.innerHTML =
        syncBannerHtml +
        (users.length === 0
          ? `<div class="card"><p class="subtext">No registered players yet.</p></div>`
          : users
              .map(
                (u) => `
              <div class="card item-card">
                <div class="item-row-between">
                  <div>
                    <strong>${escapeHtml(u.displayName)}</strong>
                    <div class="subtext mono">${escapeHtml(u.phoneNumber)}</div>
                  </div>
                  <span class="status-tag ${u.accountStatus === "ACTIVE" ? "approved" : "rejected"}">${escapeHtml(u.accountStatus)}</span>
                </div>
                <div class="item-row-between">
                  <span class="mono text-green text-bold">Balance: ${escapeHtml(formatCredits(u.virtualBalance))}</span>
                  <span class="subtext">Bets: ${u.totalBetsCount}</span>
                </div>
                <div class="admin-actions-row">
                  <button type="button" class="btn btn-green" data-credit="${escapeHtml(u.userId)}">+৳1,000</button>
                  <button type="button" class="btn btn-red" data-debit="${escapeHtml(u.userId)}">-৳1,000</button>
                  <button type="button" class="btn btn-outline-sm" data-toggle-status="${escapeHtml(u.userId)}">
                    ${u.accountStatus === "ACTIVE" ? "Suspend" : "Activate"}
                  </button>
                </div>
                <div class="admin-actions-row" style="margin-top: 8px;">
                  <input type="number" class="bet-amount-input mono" data-custom-amt-for="${escapeHtml(u.userId)}" placeholder="Custom ৳" min="1" max="10000000" style="flex: 1; min-width: 110px;" />
                  <button type="button" class="btn btn-green" data-custom-credit="${escapeHtml(u.userId)}">Credit</button>
                </div>
              </div>`
              )
              .join(""));

      body.querySelectorAll("[data-credit]").forEach((btn) => {
        btn.addEventListener("click", () => adjustUserBalance(btn.dataset.credit, 1000));
      });
      body.querySelectorAll("[data-debit]").forEach((btn) => {
        btn.addEventListener("click", () => adjustUserBalance(btn.dataset.debit, -1000));
      });
      body.querySelectorAll("[data-custom-credit]").forEach((btn) => {
        btn.addEventListener("click", () => {
          const uid = btn.dataset.customCredit;
          const inp = body.querySelector(`[data-custom-amt-for="${uid}"]`);
          const amt = Math.round(Number(inp ? inp.value : 0));
          if (!Number.isFinite(amt) || amt <= 0) {
            showToast("Enter a valid positive credit amount.", "error");
            return;
          }
          adjustUserBalance(uid, amt);
        });
      });
      body.querySelectorAll("[data-toggle-status]").forEach((btn) => {
        btn.addEventListener("click", () => toggleUserStatus(btn.dataset.toggleStatus));
      });
    } else if (adminTab === "rounds") {
      body.innerHTML =
        syncBannerHtml +
        (rounds.length === 0
          ? `<div class="card"><p class="subtext">No completed rounds recorded yet.</p></div>`
          : rounds
              .slice(0, 60)
              .map(
                (r) => `
              <div class="card item-card">
                <div class="item-row-between">
                  <strong>Round #${r.roundNumber}</strong>
                  <span class="mult-badge mono ${badgeClassForMultiplier(r.crashMultiplier)}">${escapeHtml(
                    formatMultiplier(r.crashMultiplier)
                  )}</span>
                </div>
                <div class="item-row-between">
                  <span class="subtext">Pool: ${escapeHtml(formatCredits(r.totalBetVolume))} • Payout: ${escapeHtml(
                    formatCredits(r.totalPayoutVolume)
                  )}</span>
                  <span class="mono text-green">Profit: ${escapeHtml(formatSignedCredits(r.totalBetVolume - r.totalPayoutVolume))}</span>
                </div>
              </div>`
              )
              .join(""));
    } else if (adminTab === "settings") {
      body.innerHTML = `
        <form id="admin-settings-form" class="card stack-form">
          <div class="field-group">
            <label for="set-min-bet">Min Bet (৳)</label>
            <input id="set-min-bet" type="number" value="${settings.minBet}" min="10" max="100000" />
          </div>
          <div class="field-group">
            <label for="set-max-bet">Max Bet (৳)</label>
            <input id="set-max-bet" type="number" value="${settings.maxBet}" min="10" max="10000000" />
          </div>
          <div class="field-group">
            <label for="set-edge">House Profit % (1 - 50)</label>
            <input id="set-edge" type="number" step="0.5" value="${settings.houseEdgePercent}" min="1" max="50" />
          </div>
          <div class="field-group">
            <label for="set-max-mult">Max Multiplier</label>
            <input id="set-max-mult" type="number" step="1" value="${settings.maxMultiplier}" min="5" max="10000" />
          </div>
          <div class="field-group">
            <label for="set-bkash">Admin bKash Number</label>
            <input id="set-bkash" type="text" value="${escapeHtml(settings.bkashNumber)}" maxlength="16" />
          </div>
          <div class="field-group">
            <label for="set-nagad">Admin Nagad Number</label>
            <input id="set-nagad" type="text" value="${escapeHtml(settings.nagadNumber)}" maxlength="16" />
          </div>
          <div class="field-group">
            <label for="set-admin-pass">New Admin Password (optional)</label>
            <input id="set-admin-pass" type="password" placeholder="Leave blank to keep current" />
          </div>
          <button type="submit" class="btn btn-green btn-lg">Save Settings</button>
        </form>
      `;

      document.getElementById("admin-settings-form").addEventListener("submit", async (e) => {
        e.preventDefault();
        const minBet = Math.max(10, Math.min(100000, Number(document.getElementById("set-min-bet").value) || 10));
        const maxBet = Math.max(minBet, Math.min(10000000, Number(document.getElementById("set-max-bet").value) || 50000));
        const houseEdgePercent = Math.max(1, Math.min(50, Number(document.getElementById("set-edge").value) || 5));
        const maxMultiplier = Math.max(5, Math.min(10000, Number(document.getElementById("set-max-mult").value) || 250));
        const bkashNumber = normalizePhoneNumber(document.getElementById("set-bkash").value).slice(0, 16);
        const nagadNumber = normalizePhoneNumber(document.getElementById("set-nagad").value).slice(0, 16);
        const newPass = document.getElementById("set-admin-pass").value.trim();

        if (bkashNumber && (bkashNumber.length < 6 || bkashNumber.length > 16)) {
          showToast("bKash number must be 6–16 digits (or leave blank).", "error");
          return;
        }
        if (nagadNumber && (nagadNumber.length < 6 || nagadNumber.length > 16)) {
          showToast("Nagad number must be 6–16 digits (or leave blank).", "error");
          return;
        }
        let nextAdminHash = settings.adminPinHash;
        if (newPass) {
          if (newPass.length < 4) {
            showToast("Admin password must be at least 4 characters.", "error");
            return;
          }
          nextAdminHash = await sha256Hex(newPass);
        }

        const saved = saveSettings({
          minBet,
          maxBet,
          houseEdgePercent,
          maxMultiplier,
          demoStartingBalance: 0,
          zeroDefaultStartingBalance: 0,
          bkashNumber,
          nagadNumber,
          maintenanceMode: false,
          liveMaintenanceEnabled: false,
          adminPinHash: nextAdminHash,
        });
        try {
          await fsSetDoc("game_settings/config", saved, {}, 10000);
        } catch (err) {
          showToast(formatCloudError(err, "Failed to save settings to cloud."), "error");
          return;
        }
        showToast("Settings & bKash/Nagad numbers saved.", "success");
        renderAdminPanel();
      });
    }
  }

  async function processAdminTx(txId, approve) {
    const txs = getTransactions();
    const tx = txs.find((t) => String(t.id) === String(txId) || String(t._docId || "") === String(txId));
    if (!tx || tx.status !== "PENDING") {
      showToast("Transaction is already processed.", "error");
      return;
    }

    const now = Date.now();
    try {
      if (approve) {
        const users = getUsers();
        let user = users.find((u) => u.userId === tx.userId);
        if (!user) {
          user = await fsGetDoc(`users/${tx.userId}`, 9000);
          if (user) upsertUserCache(user);
        }
        if (!user) {
          showToast("User account not found in Firestore.", "error");
          return;
        }
        const delta = tx.type === "DEPOSIT" ? tx.amount : tx.type === "WITHDRAWAL" ? -tx.amount : 0;
        const freshRemoteUser = await fsGetDoc(`users/${tx.userId}`, 9000).catch(() => null);
        const baseBalance = freshRemoteUser ? Number(freshRemoteUser.virtualBalance || 0) : Number(user.virtualBalance || 0);
        if (baseBalance + delta < 0) {
          showToast("Insufficient user balance for withdrawal approval.", "error");
          return;
        }
        const nextBalance = Math.min(1000000000, baseBalance + delta);
        const updatedUser = { ...(freshRemoteUser || user), virtualBalance: nextBalance, updatedAt: now };

        await syncUserToCloud(updatedUser, ["virtualBalance", "updatedAt"]);
        await fsSetDoc(
          `wallet_transactions/${tx.id}`,
          { status: "APPROVED", adminNote: "Approved by Admin", updatedAt: now },
          { mergeFields: ["status", "adminNote", "updatedAt"] },
          10000
        );

        upsertUserCache(updatedUser);
        tx.status = "APPROVED";
        tx.adminNote = "Approved by Admin";
      } else {
        await fsSetDoc(
          `wallet_transactions/${tx.id}`,
          { status: "REJECTED", adminNote: "Rejected by Admin", updatedAt: now },
          { mergeFields: ["status", "adminNote", "updatedAt"] },
          10000
        );
        tx.status = "REJECTED";
        tx.adminNote = "Rejected by Admin";
      }
      tx.updatedAt = now;
      saveTransactions(txs);
      showToast(approve ? "Transaction approved and balance updated." : "Transaction rejected.", "success");
      renderAdminPanel();
    } catch (err) {
      showToast(formatCloudError(err, "Failed to update Firestore. Check internet or Firebase quota."), "error");
    }
  }

  async function adjustUserBalance(userId, delta) {
    const users = getUsers();
    let user = users.find((u) => u.userId === userId);
    if (!user) return;
    const now = Date.now();
    try {
      const freshRemote = await fsGetDoc(`users/${user.userId}`, 9000).catch(() => null);
      const baseBalance = freshRemote ? Number(freshRemote.virtualBalance || 0) : Number(user.virtualBalance || 0);
      const nextBalance = Math.max(0, Math.min(1000000000, baseBalance + delta));
      const updatedUser = { ...(freshRemote || user), virtualBalance: nextBalance, updatedAt: now };

      const txIdNum = now * 100 + Math.floor(Math.random() * 100);
      const txRecord = {
        id: txIdNum,
        userId: updatedUser.userId,
        userName: updatedUser.displayName,
        type: delta >= 0 ? "ADMIN_CREDIT" : "ADMIN_DEBIT",
        amount: Math.max(10, Math.abs(nextBalance - baseBalance)),
        method: "Admin Adjustment",
        accountNumber: "",
        transactionId: "",
        referenceNote: "Admin balance update",
        status: "APPROVED",
        adminNote: "Processed by Admin",
        createdAt: now,
        updatedAt: now,
      };

      await syncUserToCloud(updatedUser, ["virtualBalance", "updatedAt"]);
      await fsSetDoc(`wallet_transactions/${txIdNum}`, txRecord, {}, 10000);

      upsertUserCache(updatedUser);
      const txs = getTransactions();
      txs.unshift(txRecord);
      saveTransactions(txs);

      showToast(`Updated ${updatedUser.displayName}'s balance.`, "success");
      renderAdminPanel();
    } catch (err) {
      showToast(formatCloudError(err, "Could not deliver balance to cloud. Check internet or Firebase quota."), "error");
    }
  }

  async function toggleUserStatus(userId) {
    const users = getUsers();
    const user = users.find((u) => u.userId === userId);
    if (!user) return;
    const nextStatus = user.accountStatus === "ACTIVE" ? "SUSPENDED" : "ACTIVE";
    const now = Date.now();
    try {
      await syncUserToCloud({ ...user, accountStatus: nextStatus, updatedAt: now }, ["accountStatus", "updatedAt"]);
      user.accountStatus = nextStatus;
      user.updatedAt = now;
      saveUsers(users);
      showToast(`${user.displayName} is now ${user.accountStatus}.`, "success");
      renderAdminPanel();
    } catch (err) {
      showToast(formatCloudError(err, "Failed to update user status."), "error");
    }
  }

  // --- Wire UI Events ---
  function bindEvents() {
    document.getElementById("tab-login-btn").addEventListener("click", () => setAuthMode(false));
    document.getElementById("tab-register-btn").addEventListener("click", () => setAuthMode(true));
    document.getElementById("auth-form").addEventListener("submit", handleAuthSubmit);

    document.getElementById("toggle-auth-password").addEventListener("click", () => {
      const input = document.getElementById("auth-password");
      input.type = input.type === "password" ? "text" : "password";
    });

    document.getElementById("suspended-logout-btn").addEventListener("click", () => {
      setSession({ type: "logged_out" });
      renderAppRoot();
    });

    document.querySelectorAll(".nav-item").forEach((btn) => {
      btn.addEventListener("click", () => switchPlayerRoute(btn.dataset.route));
    });

    document.getElementById("header-balance-chip").addEventListener("click", () => switchPlayerRoute("wallet"));

    document.querySelectorAll(".bet-slot-card .pill-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = Number(btn.dataset.slot);
        const isAuto = btn.dataset.mode === "auto";
        arena.slots[idx].autoMode = isAuto;
        btn.parentElement.querySelectorAll(".pill-btn").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
      });
    });

    document.querySelectorAll(".step-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = Number(btn.dataset.slot);
        const step = Number(btn.dataset.step);
        const settings = getSettings();
        arena.slots[idx].betAmount = Math.max(settings.minBet, Math.min(settings.maxBet, arena.slots[idx].betAmount + step));
        renderGameHeaderAndSlots();
      });
    });

    document.querySelectorAll(".bet-slot-card .chip-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = Number(btn.dataset.slot);
        const preset = Number(btn.dataset.preset);
        const settings = getSettings();
        arena.slots[idx].betAmount = Math.max(settings.minBet, Math.min(settings.maxBet, preset));
        renderGameHeaderAndSlots();
      });
    });

    [1, 2].forEach((idx) => {
      document.getElementById(`slot-amount-${idx}`).addEventListener("input", (e) => {
        const val = Number(e.target.value);
        if (Number.isFinite(val) && val > 0) {
          arena.slots[idx].betAmount = Math.round(val);
          const sub = document.querySelector(`#slot-action-${idx} .action-sub`);
          if (arena.slots[idx].status === "IDLE") sub.textContent = formatCredits(arena.slots[idx].betAmount);
        }
      });

      document.getElementById(`slot-autocash-toggle-${idx}`).addEventListener("change", (e) => {
        arena.slots[idx].autoCashoutEnabled = e.target.checked;
      });

      document.getElementById(`slot-autocash-target-${idx}`).addEventListener("change", (e) => {
        const val = Math.max(1.05, Math.min(1000, Math.round((Number(e.target.value) || 2) * 100) / 100));
        arena.slots[idx].autoCashoutTarget = val;
        e.target.value = val.toFixed(2);
      });

      document.getElementById(`slot-action-${idx}`).addEventListener("click", () => handleSlotAction(idx));
    });

    document.getElementById("open-history-modal-btn").addEventListener("click", () => {
      const list = document.getElementById("modal-rounds-list");
      list.innerHTML =
        arena.recentRounds.length === 0
          ? `<p class="subtext">Waiting for live round...</p>`
          : arena.recentRounds
              .map(
                (r) => `
              <div class="item-card">
                <div class="item-row-between">
                  <div>
                    <strong>Round #${r.roundNumber}</strong>
                    <div class="subtext mono">Seed: ${escapeHtml(r.seedHash)}</div>
                  </div>
                  <span class="mult-badge mono ${badgeClassForMultiplier(r.crashMultiplier)}">${escapeHtml(
                    formatMultiplier(r.crashMultiplier)
                  )}</span>
                </div>
              </div>`
              )
              .join("");
      document.getElementById("history-modal").classList.remove("hidden");
    });

    document.getElementById("close-history-modal-btn").addEventListener("click", () => {
      document.getElementById("history-modal").classList.add("hidden");
    });

    document.getElementById("wallet-tab-deposit").addEventListener("click", () => {
      walletTab = "DEPOSIT";
      renderWalletScreen();
    });
    document.getElementById("wallet-tab-withdraw").addEventListener("click", () => {
      walletTab = "WITHDRAWAL";
      renderWalletScreen();
    });
    document.querySelectorAll(".channel-chip").forEach((chip) => {
      chip.addEventListener("click", () => {
        selectedChannel = chip.dataset.method;
        document.querySelectorAll(".channel-chip").forEach((c) => c.classList.remove("active"));
        chip.classList.add("active");
        renderWalletScreen();
      });
    });
    document.querySelectorAll(".wallet-amt-chip").forEach((chip) => {
      chip.addEventListener("click", () => {
        document.getElementById("wallet-amount").value = chip.dataset.amt;
      });
    });
    document.getElementById("copy-admin-number-btn").addEventListener("click", async () => {
      const text = document.getElementById("admin-channel-number").textContent;
      if (navigator.clipboard) {
        try {
          await navigator.clipboard.writeText(text);
          showToast(`Copied ${text}`, "success");
        } catch (_) {
          showToast(text);
        }
      }
    });
    document.getElementById("wallet-form").addEventListener("submit", handleWalletSubmit);

    document.getElementById("profile-update-form").addEventListener("submit", handleProfileUpdate);
    document.getElementById("history-tab-bets").addEventListener("click", () => {
      profileHistoryTab = "BETS";
      renderProfileScreen();
    });
    document.getElementById("history-tab-rounds").addEventListener("click", () => {
      profileHistoryTab = "ROUNDS";
      renderProfileScreen();
    });
    document.getElementById("player-logout-btn").addEventListener("click", () => {
      document.getElementById("wallet-account").value = "";
      setSession({ type: "logged_out" });
      renderAppRoot();
    });

    document.querySelectorAll("#admin-tabs .filter-chip").forEach((chip) => {
      chip.addEventListener("click", () => {
        adminTab = chip.dataset.adminTab;
        renderAdminPanel();
      });
    });
    const adminRefreshBtn = document.getElementById("admin-refresh-btn");
    if (adminRefreshBtn) {
      adminRefreshBtn.addEventListener("click", async () => {
        adminRefreshBtn.disabled = true;
        adminRefreshBtn.textContent = "Syncing...";
        try {
          await syncAndRenderAdminPanel();
          if (adminSyncError) {
            showToast(adminSyncError, "error");
          } else {
            showToast("Synced latest requests, users, and bets.", "success");
          }
        } finally {
          adminRefreshBtn.disabled = false;
          adminRefreshBtn.textContent = "Refresh";
        }
      });
    }
    document.getElementById("admin-logout-btn").addEventListener("click", () => {
      stopAdminPolling();
      setSession({ type: "logged_out" });
      renderAppRoot();
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    bindEvents();
    renderAppRoot();
  });
})();
