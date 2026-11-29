(() => {
  "use strict";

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
    maxMultiplier: 100.0,
    demoStartingBalance: 10000,
    maintenanceMode: false,
    adminPinHash: "", // Set on first admin login in this browser
    bkashNumber: "01700000000",
    nagadNumber: "01800000000",
    updatedAt: Date.now(),
  };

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
    return { ...DEFAULT_SETTINGS, ...readJson(STORAGE_KEYS.SETTINGS, {}) };
  }

  function saveSettings(next) {
    const merged = { ...getSettings(), ...next, updatedAt: Date.now() };
    writeJson(STORAGE_KEYS.SETTINGS, merged);
    return merged;
  }

  function getUsers() {
    return readJson(STORAGE_KEYS.USERS, []);
  }

  function saveUsers(users) {
    writeJson(STORAGE_KEYS.USERS, users);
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
      adminView.classList.remove("hidden");
      renderAdminPanel();
      return;
    }

    if (session.type === "player") {
      const user = getCurrentUser();
      if (!user) {
        setSession({ type: "logged_out" });
        stopFlightLoop();
        authView.classList.remove("hidden");
        updateAuthHint();
        return;
      }
      if (user.accountStatus === "SUSPENDED") {
        stopFlightLoop();
        suspendedView.classList.remove("hidden");
        return;
      }
      playerShell.classList.remove("hidden");
      syncRecentRoundsFromStorage(user.userId);
      switchPlayerRoute(currentRoute);
      startFlightLoop();
      return;
    }

    stopFlightLoop();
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
    } else if (route === "profile") {
      renderProfileScreen();
    }
  }

  // --- Auth Flow ---
  function updateAuthHint() {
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
        saveSettings({ adminPinHash: newHash });
        setSession({ type: "admin" });
        document.getElementById("auth-form").reset();
        showToast("Admin password claimed for this browser.", "success");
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
    const users = getUsers();
    const existing = users.find((u) => u.phoneNumber === phone);

    if (isRegisterMode) {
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
      const settings = getSettings();
      const now = Date.now();
      const newUser = {
        userId: randomId("usr"),
        displayName: safeName,
        phoneNumber: phone,
        passwordHash: pinHash,
        virtualBalance: Math.max(100, Math.min(10000000, Number(settings.demoStartingBalance) || 10000)),
        totalBetsCount: 0,
        totalWinsCount: 0,
        totalWagered: 0,
        totalWon: 0,
        accountStatus: "ACTIVE",
        lastActiveAt: now,
        createdAt: now,
        updatedAt: now,
      };
      users.push(newUser);
      saveUsers(users);
      setSession({ type: "player", userId: newUser.userId });
      document.getElementById("auth-form").reset();
      currentRoute = "game";
      renderAppRoot();
    } else {
      if (!existing) {
        errorBox.textContent = "Account not found for this phone number. Please Register first.";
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
      saveUsers(users);
      setSession({ type: "player", userId: existing.userId });
      document.getElementById("auth-form").reset();
      currentRoute = "game";
      renderAppRoot();
    }
  }

  // --- Game Engine (95% Win Payout / 5% Admin Profit) ---
  function syncRecentRoundsFromStorage(userId) {
    if (arena.recentRounds.length > 0) return;
    const rounds = getRounds().filter((r) => r.createdByUserId === userId);
    if (rounds.length > 0) {
      const maxRound = rounds.reduce((acc, r) => Math.max(acc, r.roundNumber), 0);
      arena.roundNumber = Math.max(arena.roundNumber, maxRound + 1);
      arena.recentRounds = rounds.slice(0, 24).map((r) => ({
        roundNumber: r.roundNumber,
        crashMultiplier: r.crashMultiplier,
        seedHash: r.serverSeedHash,
      }));
    }
  }

  function generateSimulatedCoPlayers() {
    const names = [
      "SkyKing", "Nadia_BD", "TurboAce", "RatonX", "Vortex99",
      "FalconPro", "MinaFly", "ApexJet", "Sadia77", "RedBaron",
      "ZahinVIP", "AeroPulse",
    ];
    const amounts = [100, 200, 500, 1000, 2000, 5000, 10000];
    const shuffled = [...names].sort(() => Math.random() - 0.5);
    const count = 8 + Math.floor(Math.random() * 4);
    return shuffled.slice(0, count).map((name, index) => {
      const amt = amounts[Math.floor(Math.random() * amounts.length)];
      const target = Math.round((1.2 + Math.random() * 4.5) * 100) / 100;
      return {
        id: `sim_${index}_${name}`,
        playerName: name,
        betAmount: amt,
        targetCashout: target,
        cashedOutAt: null,
        payoutAmount: 0,
        isCurrentUser: false,
      };
    });
  }

  function generateCrashOutcome(roundNumber, settings) {
    const users = getUsers();
    const totalWagered = users.reduce((s, u) => s + (u.totalWagered || 0), 0);
    const totalWon = users.reduce((s, u) => s + (u.totalWon || 0), 0);
    const configuredEdge = Math.max(1.0, Math.min(50.0, Number(settings.houseEdgePercent) || 5.0));
    const maxMult = Math.max(5.0, Math.min(10000.0, Number(settings.maxMultiplier) || 100.0));
    const targetPayoutRatio = (100.0 - configuredEdge) / 100.0;

    let effectiveEdge = configuredEdge;
    if (totalWagered >= 500) {
      const actualRatio = totalWon / totalWagered;
      const drift = actualRatio - targetPayoutRatio;
      effectiveEdge = Math.max(
        Math.max(1.0, configuredEdge * 0.65),
        Math.min(Math.min(48.0, configuredEdge * 1.65), configuredEdge + drift * 35.0)
      );
    }

    const edgeFraction = effectiveEdge / 100.0;
    const u = Math.max(0.0001, Math.min(0.9999, Math.random()));
    const edgeFactor = Math.max(0.5, Math.min(0.99, 1.0 - edgeFraction));
    const raw = u < edgeFraction ? 1.0 : Math.max(1.01, Math.min(maxMult, edgeFactor / (1.0 - u)));
    const crashPoint = Math.max(1.0, Math.min(maxMult, Math.round(raw * 100) / 100));
    const seedHash = sha256HexSync(`${roundNumber}:${Date.now()}:${Math.random()}`).slice(0, 16);
    return { crashPoint, seedHash };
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
    if (settings.maintenanceMode) {
      showToast("Game is currently in maintenance mode.", "error");
      return;
    }
    const slot = arena.slots[slotIndex];
    if (slot.betAmount < settings.minBet || slot.betAmount > settings.maxBet) {
      showToast(`Bet must be between ${formatCredits(settings.minBet)} and ${formatCredits(settings.maxBet)}`, "error");
      return;
    }
    if (user.virtualBalance < slot.betAmount) {
      showToast("Insufficient virtual balance. Request a refill in Wallet.", "error");
      return;
    }

    updateCurrentUser((u) => ({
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

    arena.livePlayers = [
      {
        id: `you_${slotIndex}`,
        playerName: `${user.displayName} (S${slotIndex})`,
        betAmount: slot.betAmount,
        targetCashout: slot.autoCashoutEnabled ? slot.autoCashoutTarget : 999.0,
        cashedOutAt: null,
        payoutAmount: 0,
        isCurrentUser: true,
      },
      ...arena.livePlayers.filter((p) => p.id !== `you_${slotIndex}`),
    ];

    renderGameHeaderAndSlots();
    renderLivePlayers();
  }

  function cancelQueuedBet(slotIndex) {
    const slot = arena.slots[slotIndex];
    if (slot.status !== "QUEUED_NEXT_ROUND") return;
    updateCurrentUser((u) => ({
      ...u,
      virtualBalance: u.virtualBalance + slot.betAmount,
      totalBetsCount: Math.max(0, u.totalBetsCount - 1),
      totalWagered: Math.max(0, u.totalWagered - slot.betAmount),
      updatedAt: Date.now(),
    }));
    slot.status = "IDLE";
    slot.cashedOutMultiplier = 0;
    slot.payoutAmount = 0;
    arena.livePlayers = arena.livePlayers.filter((p) => p.id !== `you_${slotIndex}`);
    renderGameHeaderAndSlots();
    renderLivePlayers();
  }

  function cashOutSlot(slotIndex, overrideMult = null) {
    if (arena.phase !== "FLYING") return;
    const slot = arena.slots[slotIndex];
    if (slot.status !== "ACTIVE_IN_FLIGHT") return;

    const rawMult = overrideMult ?? arena.currentMultiplier;
    const multiplier = Math.max(1.0, Math.round(rawMult * 100) / 100);
    const payout = Math.round(slot.betAmount * multiplier);
    const alreadyPaid = arena.livePlayers.reduce((sum, p) => sum + p.payoutAmount, 0);

    if (arena.currentRoundPoolSize > 0 && alreadyPaid + payout > arena.currentRoundPayoutCap) {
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

    slot.status = "CASHED_OUT";
    slot.cashedOutMultiplier = multiplier;
    slot.payoutAmount = payout;

    arena.livePlayers = arena.livePlayers.map((entry) =>
      entry.id === `you_${slotIndex}`
        ? { ...entry, cashedOutAt: multiplier, payoutAmount: payout }
        : entry
    );

    if (arena.currentRoundPoolSize > 0 && alreadyPaid + payout >= arena.currentRoundPayoutCap) {
      arena.poolCapForcedCrash = true;
    }

    const bets = getBets();
    bets.unshift({
      id: Date.now() + slotIndex,
      userId: user.userId,
      roundNumber: arena.roundNumber,
      slotIndex,
      betAmount: slot.betAmount,
      autoBet: slot.autoMode,
      autoCashoutTarget: slot.autoCashoutEnabled ? slot.autoCashoutTarget : 0,
      cashoutMultiplier: multiplier,
      crashMultiplier: arena.crashPoint,
      payoutAmount: payout,
      netProfit: profit,
      outcome: "WON",
      createdAt: Date.now(),
    });
    saveBets(bets);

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
    } else if (slot.status === "QUEUED_NEXT_ROUND" && (arena.phase === "WAITING" || arena.phase === "CRASHED")) {
      cancelQueuedBet(slotIndex);
    } else if (slot.status === "ACTIVE_IN_FLIGHT" && arena.phase === "FLYING") {
      cashOutSlot(slotIndex);
    }
  }

  function startFlightLoop() {
    if (flightLoopHandle) return;
    let phaseStartedAt = performance.now();
    beginWaitingRound();
    phaseStartedAt = performance.now();

    function beginWaitingRound() {
      const settings = getSettings();
      const { crashPoint, seedHash } = generateCrashOutcome(arena.roundNumber, settings);
      arena.phase = "WAITING";
      arena.countdownSeconds = 4.8;
      arena.currentMultiplier = 1.0;
      arena.crashPoint = crashPoint;
      arena.flightElapsedSec = 0;
      arena.currentSeedHash = seedHash;
      hideFlightNotification();

      [1, 2].forEach((idx) => {
        const s = arena.slots[idx];
        if (s.status === "CASHED_OUT" || s.status === "LOST") {
          s.status = "IDLE";
          s.cashedOutMultiplier = 0;
          s.payoutAmount = 0;
        }
      });

      const existingYou = arena.livePlayers.filter((p) => p.isCurrentUser);
      arena.livePlayers = [...existingYou, ...generateSimulatedCoPlayers()];

      [1, 2].forEach((idx) => {
        if (arena.slots[idx].autoMode && arena.slots[idx].status === "IDLE") {
          placeBetInSlot(idx);
        }
      });
      renderGameStageHud();
      renderGameHeaderAndSlots();
      renderRoundHistoryStrip();
      renderLivePlayers();
    }

    function beginFlyingPhase() {
      const settings = getSettings();
      const prePool = arena.livePlayers.reduce((sum, p) => sum + p.betAmount, 0);
      const retentionRatio = Math.max(1.0, Math.min(50.0, settings.houseEdgePercent)) / 100.0;
      const minHouseRetention = Math.ceil(prePool * retentionRatio);
      arena.currentRoundPoolSize = prePool;
      arena.currentRoundPayoutCap = Math.max(0, prePool - minHouseRetention);
      arena.poolCapForcedCrash = false;

      [1, 2].forEach((idx) => {
        if (arena.slots[idx].status === "QUEUED_NEXT_ROUND") {
          arena.slots[idx].status = "ACTIVE_IN_FLIGHT";
        }
      });

      arena.phase = "FLYING";
      arena.currentMultiplier = 1.0;
      arena.flightElapsedSec = 0;
      hideFlightNotification();
      phaseStartedAt = performance.now();
      renderGameHeaderAndSlots();
    }

    function endRoundCrash(finalMultiplier) {
      arena.phase = "CRASHED";
      arena.currentMultiplier = finalMultiplier;
      phaseStartedAt = performance.now();

      let lossSum = 0;
      const user = getCurrentUser();
      const bets = getBets();

      [1, 2].forEach((idx) => {
        const s = arena.slots[idx];
        if (s.status === "ACTIVE_IN_FLIGHT") {
          s.status = "LOST";
          lossSum += s.betAmount;
          if (user) {
            bets.unshift({
              id: Date.now() + idx,
              userId: user.userId,
              roundNumber: arena.roundNumber,
              slotIndex: idx,
              betAmount: s.betAmount,
              autoBet: s.autoMode,
              autoCashoutTarget: s.autoCashoutEnabled ? s.autoCashoutTarget : 0,
              cashoutMultiplier: 0,
              crashMultiplier: finalMultiplier,
              payoutAmount: 0,
              netProfit: -s.betAmount,
              outcome: "LOST",
              createdAt: Date.now(),
            });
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

      if (user) {
        const rounds = getRounds();
        rounds.unshift({
          id: Date.now(),
          createdByUserId: user.userId,
          roundNumber: arena.roundNumber,
          crashMultiplier: finalMultiplier,
          serverSeedHash: arena.currentSeedHash,
          totalPlayers: Math.max(1, arena.livePlayers.length),
          totalBetVolume: arena.livePlayers.reduce((s, p) => s + p.betAmount, 0),
          totalPayoutVolume: arena.livePlayers.reduce((s, p) => s + p.payoutAmount, 0),
          createdAt: Date.now(),
        });
        saveRounds(rounds);
      }

      arena.recentRounds = [
        {
          roundNumber: arena.roundNumber,
          crashMultiplier: finalMultiplier,
          seedHash: arena.currentSeedHash,
        },
        ...arena.recentRounds,
      ].slice(0, 30);

      renderRoundHistoryStrip();
      renderGameHeaderAndSlots();
      renderLivePlayers();
    }

    function tick(now) {
      if (getSession().type !== "player") {
        flightLoopHandle = null;
        return;
      }

      if (arena.phase === "WAITING") {
        const elapsed = (now - phaseStartedAt) / 1000;
        arena.countdownSeconds = Math.max(0, 4.8 - elapsed);
        if (arena.countdownSeconds <= 0) {
          beginFlyingPhase();
        }
      } else if (arena.phase === "FLYING") {
        const elapsedSec = (now - phaseStartedAt) / 1000;
        arena.flightElapsedSec = elapsedSec;
        const displayMult = Math.max(1.0, Math.round(Math.exp(0.088 * elapsedSec) * 100) / 100);

        if (displayMult >= arena.crashPoint) {
          endRoundCrash(arena.crashPoint);
        } else if (arena.poolCapForcedCrash) {
          endRoundCrash(displayMult);
        } else {
          let paidSoFar = arena.livePlayers.reduce((s, p) => s + p.payoutAmount, 0);
          let poolExceeded = false;
          let playersChanged = false;

          arena.livePlayers = arena.livePlayers.map((p) => {
            if (!p.isCurrentUser && p.cashedOutAt == null && displayMult >= p.targetCashout) {
              const payout = Math.round(p.betAmount * p.targetCashout);
              if (arena.currentRoundPoolSize === 0 || paidSoFar + payout <= arena.currentRoundPayoutCap) {
                paidSoFar += payout;
                playersChanged = true;
                return { ...p, cashedOutAt: p.targetCashout, payoutAmount: payout };
              }
              poolExceeded = true;
            }
            return p;
          });

          if (arena.currentRoundPoolSize > 0 && paidSoFar >= arena.currentRoundPayoutCap) {
            poolExceeded = true;
          }

          arena.currentMultiplier = displayMult;

          if (poolExceeded) {
            endRoundCrash(displayMult);
          } else {
            [1, 2].forEach((idx) => {
              const s = arena.slots[idx];
              if (s.status === "ACTIVE_IN_FLIGHT" && s.autoCashoutEnabled && arena.currentMultiplier >= s.autoCashoutTarget) {
                cashOutSlot(idx, s.autoCashoutTarget);
              }
            });

            if (arena.poolCapForcedCrash) {
              endRoundCrash(arena.currentMultiplier);
            } else if (arena.currentRoundPoolSize > 0) {
              const paidNow = arena.livePlayers.reduce((s, p) => s + p.payoutAmount, 0);
              const activeUserStake =
                (arena.slots[1].status === "ACTIVE_IN_FLIGHT" ? arena.slots[1].betAmount : 0) +
                (arena.slots[2].status === "ACTIVE_IN_FLIGHT" ? arena.slots[2].betAmount : 0);
              if (
                paidNow >= arena.currentRoundPayoutCap ||
                (activeUserStake > 0 && paidNow + Math.round(activeUserStake * displayMult) > arena.currentRoundPayoutCap)
              ) {
                endRoundCrash(displayMult);
              }
            }

            if (playersChanged && arena.phase === "FLYING") {
              renderLivePlayers();
            }
          }
        }
      } else if (arena.phase === "CRASHED") {
        const elapsed = (now - phaseStartedAt) / 1000;
        if (elapsed >= 3.0) {
          arena.roundNumber += 1;
          beginWaitingRound();
          phaseStartedAt = performance.now();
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

    // Subtle grid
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

    // Area gradient under curve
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

    // Glowing flight trajectory line
    ctx.beginPath();
    ctx.moveTo(startX, startY);
    ctx.quadraticCurveTo(cpX, cpY, endX, endY);
    ctx.strokeStyle = arena.phase === "CRASHED" ? "#ef4444" : "#ff3352";
    ctx.lineWidth = 4;
    ctx.stroke();

    // Airplane marker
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
        sub.textContent = formatCredits(slot.betAmount);
        btn.disabled = arena.phase === "FLYING";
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
      strip.innerHTML = `<span class="subtext">First round in progress...</span>`;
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

  function handleWalletSubmit(e) {
    e.preventDefault();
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
      showToast("Withdrawal amount exceeds available virtual balance.", "error");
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
    const txs = getTransactions();
    txs.unshift({
      id: now + Math.floor(Math.random() * 1000),
      userId: user.userId,
      userName: user.displayName,
      type: walletTab,
      amount: Math.round(amount),
      method: selectedChannel,
      accountNumber: cleanAcc || rawAccount,
      transactionId: walletTab === "DEPOSIT" ? trxId : "",
      referenceNote: note || (walletTab === "DEPOSIT" ? `Demo ${selectedChannel} deposit` : `Demo ${selectedChannel} withdrawal`),
      status: "PENDING",
      adminNote: null,
      createdAt: now,
      updatedAt: now,
    });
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
  }

  // --- Profile & History Screen ---
  function renderProfileScreen() {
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
      const rounds = getRounds().filter((r) => r.createdByUserId === user.userId);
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
    updateCurrentUser((u) => ({
      ...u,
      displayName: name,
      passwordHash: newHash || u.passwordHash,
      updatedAt: Date.now(),
    }));
    document.getElementById("profile-pin-input").value = "";
    showToast("Profile & password settings saved.", "success");
    renderProfileScreen();
  }

  // --- Admin Panel ---
  function renderAdminPanel() {
    const users = getUsers();
    const txs = getTransactions();
    const bets = getBets();
    const rounds = getRounds();
    const settings = getSettings();
    const pendingTx = txs.filter((t) => t.status === "PENDING");

    document.getElementById("admin-subtitle").textContent = `${pendingTx.length} pending requests • ${bets.length} bets recorded`;
    document.querySelectorAll("#admin-tabs .filter-chip").forEach((chip) => {
      chip.classList.toggle("active", chip.dataset.adminTab === adminTab);
    });

    const body = document.getElementById("admin-panel-body");

    if (adminTab === "dashboard") {
      const activeUsers = users.filter((u) => u.accountStatus === "ACTIVE").length;
      const totalWagered = users.reduce((s, u) => s + (u.totalWagered || 0), 0);
      const totalWon = users.reduce((s, u) => s + (u.totalWon || 0), 0);
      const netHouse = totalWagered - totalWon;
      const winPct = totalWagered > 0 ? (totalWon / totalWagered) * 100 : 100 - settings.houseEdgePercent;

      body.innerHTML = `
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
      body.innerHTML = `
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
        txs.length === 0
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
              .join("");

      body.querySelectorAll("[data-tx-approve]").forEach((btn) => {
        btn.addEventListener("click", () => processAdminTx(Number(btn.dataset.txApprove), true));
      });
      body.querySelectorAll("[data-tx-reject]").forEach((btn) => {
        btn.addEventListener("click", () => processAdminTx(Number(btn.dataset.txReject), false));
      });
    } else if (adminTab === "users") {
      body.innerHTML =
        users.length === 0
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
              </div>`
              )
              .join("");

      body.querySelectorAll("[data-credit]").forEach((btn) => {
        btn.addEventListener("click", () => adjustUserBalance(btn.dataset.credit, 1000));
      });
      body.querySelectorAll("[data-debit]").forEach((btn) => {
        btn.addEventListener("click", () => adjustUserBalance(btn.dataset.debit, -1000));
      });
      body.querySelectorAll("[data-toggle-status]").forEach((btn) => {
        btn.addEventListener("click", () => toggleUserStatus(btn.dataset.toggleStatus));
      });
    } else if (adminTab === "rounds") {
      body.innerHTML =
        rounds.length === 0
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
              .join("");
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
            <label for="set-start-bal">Demo Starting Balance (৳)</label>
            <input id="set-start-bal" type="number" value="${settings.demoStartingBalance}" min="100" max="10000000" />
          </div>
          <div class="field-group">
            <label for="set-bkash">Admin bKash Number</label>
            <input id="set-bkash" type="text" value="${escapeHtml(settings.bkashNumber)}" maxlength="16" />
          </div>
          <div class="field-group">
            <label for="set-nagad">Admin Nagad Number</label>
            <input id="set-nagad" type="text" value="${escapeHtml(settings.nagadNumber)}" maxlength="16" />
          </div>
          <label class="switch-label">
            <input id="set-maintenance" type="checkbox" ${settings.maintenanceMode ? "checked" : ""} />
            <span>Maintenance Mode (Pause new bets)</span>
          </label>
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
        const maxMultiplier = Math.max(5, Math.min(10000, Number(document.getElementById("set-max-mult").value) || 100));
        const demoStartingBalance = Math.max(100, Math.min(10000000, Number(document.getElementById("set-start-bal").value) || 10000));
        const bkashNumber = normalizePhoneNumber(document.getElementById("set-bkash").value).slice(0, 16);
        const nagadNumber = normalizePhoneNumber(document.getElementById("set-nagad").value).slice(0, 16);
        const maintenanceMode = document.getElementById("set-maintenance").checked;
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

        saveSettings({
          minBet,
          maxBet,
          houseEdgePercent,
          maxMultiplier,
          demoStartingBalance,
          bkashNumber,
          nagadNumber,
          maintenanceMode,
          adminPinHash: nextAdminHash,
        });
        showToast("Settings & bKash/Nagad numbers saved.", "success");
        renderAdminPanel();
      });
    }
  }

  function processAdminTx(txId, approve) {
    const txs = getTransactions();
    const tx = txs.find((t) => t.id === txId);
    if (!tx || tx.status !== "PENDING") {
      showToast("Transaction is already processed.", "error");
      return;
    }
    const users = getUsers();
    const user = users.find((u) => u.userId === tx.userId);
    if (approve) {
      if (!user) {
        showToast("User account not found.", "error");
        return;
      }
      const delta = tx.type === "DEPOSIT" ? tx.amount : tx.type === "WITHDRAWAL" ? -tx.amount : 0;
      if (user.virtualBalance + delta < 0) {
        showToast("Insufficient user balance for withdrawal approval.", "error");
        return;
      }
      user.virtualBalance = Math.min(1000000000, user.virtualBalance + delta);
      user.updatedAt = Date.now();
      saveUsers(users);
      tx.status = "APPROVED";
      tx.adminNote = "Approved by Admin";
    } else {
      tx.status = "REJECTED";
      tx.adminNote = "Rejected by Admin";
    }
    tx.updatedAt = Date.now();
    saveTransactions(txs);
    showToast(approve ? "Transaction approved and balance updated." : "Transaction rejected.", "success");
    renderAdminPanel();
  }

  function adjustUserBalance(userId, delta) {
    const users = getUsers();
    const user = users.find((u) => u.userId === userId);
    if (!user) return;
    user.virtualBalance = Math.max(0, Math.min(1000000000, user.virtualBalance + delta));
    user.updatedAt = Date.now();
    saveUsers(users);
    showToast(`Updated ${user.displayName}'s virtual balance.`, "success");
    renderAdminPanel();
  }

  function toggleUserStatus(userId) {
    const users = getUsers();
    const user = users.find((u) => u.userId === userId);
    if (!user) return;
    user.accountStatus = user.accountStatus === "ACTIVE" ? "SUSPENDED" : "ACTIVE";
    user.updatedAt = Date.now();
    saveUsers(users);
    showToast(`${user.displayName} is now ${user.accountStatus}.`, "success");
    renderAdminPanel();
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

    // Bet slot controls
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

    // Round history modal
    document.getElementById("open-history-modal-btn").addEventListener("click", () => {
      const list = document.getElementById("modal-rounds-list");
      list.innerHTML =
        arena.recentRounds.length === 0
          ? `<p class="subtext">First round in progress...</p>`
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

    // Wallet controls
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

    // Profile controls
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

    // Admin controls
    document.querySelectorAll("#admin-tabs .filter-chip").forEach((chip) => {
      chip.addEventListener("click", () => {
        adminTab = chip.dataset.adminTab;
        renderAdminPanel();
      });
    });
    document.getElementById("admin-logout-btn").addEventListener("click", () => {
      setSession({ type: "logged_out" });
      renderAppRoot();
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    bindEvents();
    renderAppRoot();
  });
})();
