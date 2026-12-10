"use strict";

// CalcSafe Vault security helpers.
// Browser prototype only: this does not encrypt or store selected media files.

const VaultSecurity = (() => {
  const PIN_HASH_KEY = "calcsafe_vault_pin_hash";
  const PIN_SALT_KEY = "calcsafe_vault_salt";
  const PATTERN_HASH_KEY = "calcsafe_vault_pattern_hash";
  const PATTERN_SALT_KEY = "calcsafe_vault_pattern_salt";

  const encoder = new TextEncoder();

  function secureCryptoAvailable() {
    return !!(globalThis.crypto && crypto.subtle && crypto.getRandomValues);
  }

  function toHex(bytes) {
    return Array.from(bytes, b => b.toString(16).padStart(2, "0")).join("");
  }

  function fromHex(hex) {
    if (typeof hex !== "string" || !/^(?:[0-9a-f]{2})+$/i.test(hex)) {
      throw new Error("Stored security data is invalid.");
    }
    return new Uint8Array(hex.match(/.{2}/g).map(x => parseInt(x, 16)));
  }

  async function hashSecret(secret, salt) {
    const material = await crypto.subtle.importKey(
      "raw", encoder.encode(secret), "PBKDF2", false, ["deriveBits"]
    );
    const bits = await crypto.subtle.deriveBits({
      name: "PBKDF2", salt, iterations: 310000, hash: "SHA-256"
    }, material, 256);
    return toHex(new Uint8Array(bits));
  }

  function equalHex(a, b) {
    if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
    let diff = 0;
    for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
    return diff === 0;
  }

  async function saveSecret(secret, hashKey, saltKey) {
    if (!secureCryptoAvailable()) throw new Error("Secure browser connection required.");
    const salt = crypto.getRandomValues(new Uint8Array(16));
    const hash = await hashSecret(secret, salt);
    localStorage.setItem(saltKey, toHex(salt));
    localStorage.setItem(hashKey, hash);
  }

  async function verifySecret(secret, hashKey, saltKey) {
    if (!secureCryptoAvailable()) throw new Error("Secure browser connection required.");
    const savedHash = localStorage.getItem(hashKey);
    const savedSalt = localStorage.getItem(saltKey);
    if (!savedHash || !savedSalt) return false;
    return equalHex(await hashSecret(secret, fromHex(savedSalt)), savedHash);
  }

  async function createPin(pin, confirmation) {
    if (!/^[0-9]{6}$/.test(pin)) throw new Error("PIN must contain exactly 6 digits.");
    if (pin !== confirmation) throw new Error("PIN confirmation does not match.");
    if (isPinConfigured()) throw new Error("A PIN is already configured.");
    await saveSecret(pin, PIN_HASH_KEY, PIN_SALT_KEY);
    return true;
  }

  function verifyPin(pin) {
    if (!/^[0-9]{6}$/.test(pin)) return Promise.resolve(false);
    return verifySecret(pin, PIN_HASH_KEY, PIN_SALT_KEY);
  }

  function isPinConfigured() {
    return !!(localStorage.getItem(PIN_HASH_KEY) && localStorage.getItem(PIN_SALT_KEY));
  }

  function isPatternConfigured() {
    return !!(localStorage.getItem(PATTERN_HASH_KEY) && localStorage.getItem(PATTERN_SALT_KEY));
  }

  async function createPattern(pattern) {
    if (!Array.isArray(pattern) || pattern.length < 4 || pattern.length > 9 ||
        new Set(pattern).size !== pattern.length ||
        pattern.some(n => !Number.isInteger(n) || n < 0 || n > 8)) {
      throw new Error("Use 4 to 9 different dots.");
    }
    await saveSecret(pattern.join("-"), PATTERN_HASH_KEY, PATTERN_SALT_KEY);
    return true;
  }

  async function verifyPattern(pattern) {
    if (!Array.isArray(pattern) || pattern.length < 4 || pattern.length > 9 ||
        new Set(pattern).size !== pattern.length ||
        pattern.some(n => !Number.isInteger(n) || n < 0 || n > 8)) return false;
    return verifySecret(pattern.join("-"), PATTERN_HASH_KEY, PATTERN_SALT_KEY);
  }

  return Object.freeze({
    createPin, verifyPin, isPinConfigured,
    createPattern, verifyPattern, isPatternConfigured
  });
})();

window.VaultSecurity = VaultSecurity;

(() => {
  let drawing = false;
  let selected = [];
  let firstPattern = null;
  let status = null;
  let dots = [];
  let svg = null;
  let line = null;
  let lastPointer = null;

  function message(text) {
    if (status) status.textContent = text;
  }

  function showVault() {
    const pattern = document.getElementById("pattern");
    const login = document.getElementById("login");
    const vault = document.getElementById("privateVault");
    if (pattern) pattern.classList.add("hidden");
    if (login) login.classList.add("hidden");
    if (vault) vault.classList.remove("hidden");
    selected = [];
    paintDots();
  }

  function dotCenter(dot) {
    const gridRect = document.querySelector("#pattern .grid").getBoundingClientRect();
    const rect = dot.getBoundingClientRect();
    return {
      x: rect.left + rect.width / 2 - gridRect.left,
      y: rect.top + rect.height / 2 - gridRect.top
    };
  }

  function paintLines() {
    if (!line || !svg) return;
    const grid = document.querySelector("#pattern .grid");
    if (!grid) return;
    const rect = grid.getBoundingClientRect();
    if (!rect.width || !rect.height) return;
    // The pattern panel starts hidden, so its first measured size may be zero.
    // Refresh the SVG drawing coordinate system whenever the panel is visible.
    svg.setAttribute("viewBox", "0 0 " + rect.width + " " + rect.height);
    const points = selected.map(index => dotCenter(dots[index]));
    if (drawing && lastPointer) points.push(lastPointer);
    line.setAttribute("points", points.map(point => point.x + "," + point.y).join(" "));
  }

  function paintDots() {
    dots.forEach((dot, index) => {
      dot.style.background = selected.includes(index) ? "#42d6bd" : "#244b70";
      dot.style.transform = selected.includes(index) ? "scale(1.08)" : "scale(1)";
    });
    paintLines();
  }

  function addDot(dot) {
    const index = dots.indexOf(dot);
    if (index >= 0 && !selected.includes(index)) {
      selected.push(index);
      paintDots();
    }
  }

  function finishPattern() {
    if (!drawing) return;
    drawing = false;
    lastPointer = null;
    if (selected.length < 4) {
      message("کم از کم 4 مختلف نقطے منتخب کریں۔");
      selected = [];
      paintDots();
      return;
    }

    const attempt = selected.slice();
    selected = [];
    paintDots();

    (async () => {
      try {
        if (!VaultSecurity.isPatternConfigured()) {
          if (!firstPattern) {
            firstPattern = attempt;
            message("اب تصدیق کے لیے یہی Pattern دوبارہ بنائیں۔");
            return;
          }
          if (firstPattern.join("-") !== attempt.join("-")) {
            firstPattern = null;
            message("دونوں Pattern مختلف ہیں۔ دوبارہ شروع کریں۔");
            return;
          }
          await VaultSecurity.createPattern(attempt);
          firstPattern = null;
          message("Pattern محفوظ ہوگیا۔ اب اسے دوبارہ بنائیں۔");
          return;
        }

        if (await VaultSecurity.verifyPattern(attempt)) {
          message("");
          showVault();
        } else {
          message("Pattern غلط ہے۔ دوبارہ کوشش کریں۔");
        }
      } catch (error) {
        message(error.message || "Pattern مکمل نہیں ہوسکا۔");
      }
    })();
  }

  function setupPatternUI() {
    const section = document.getElementById("pattern");
    if (!section) return;
    const grid = section.querySelector(".grid");
    if (!grid) return;

    status = document.getElementById("patternMessage");
    if (!status) {
      status = document.createElement("p");
      status.id = "patternMessage";
      status.className = "small";
      grid.insertAdjacentElement("afterend", status);
    }

    grid.style.position = "relative";
    svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("aria-hidden", "true");
    svg.style.position = "absolute";
    svg.style.inset = "0";
    svg.style.width = "100%";
    svg.style.height = "100%";
    svg.style.overflow = "visible";
    svg.style.pointerEvents = "none";
    svg.style.zIndex = "0";
    const initialGridRect = grid.getBoundingClientRect();
    svg.setAttribute("viewBox", "0 0 " + initialGridRect.width + " " + initialGridRect.height);
    svg.setAttribute("preserveAspectRatio", "none");
    line = document.createElementNS("http://www.w3.org/2000/svg", "polyline");
    line.setAttribute("fill", "none");
    line.setAttribute("stroke", "#42d6bd");
    line.setAttribute("stroke-width", "5");
    line.setAttribute("stroke-linecap", "round");
    line.setAttribute("stroke-linejoin", "round");
    line.setAttribute("opacity", "0.95");
    svg.appendChild(line);
    grid.prepend(svg);

    dots = Array.from(grid.querySelectorAll(".dot"));
    dots.forEach(dot => {
      dot.style.position = "relative";
      dot.style.zIndex = "1";
      dot.removeAttribute("onclick");
      dot.style.touchAction = "none";
      dot.addEventListener("pointerdown", event => {
        event.preventDefault();
        if (drawing) return;
        drawing = true;
        selected = [];
        lastPointer = null;
        addDot(dot);
      });
      dot.addEventListener("pointerenter", event => {
        if (drawing && (event.buttons === 1 || event.pointerType === "touch")) addDot(dot);
      });
    });

    document.addEventListener("pointermove", event => {
      if (!drawing) return;
      const target = document.elementFromPoint(event.clientX, event.clientY);
      const dot = target && target.closest ? target.closest("#pattern .dot") : null;
      if (dot) addDot(dot);

      const rect = grid.getBoundingClientRect();
      lastPointer = { x: event.clientX - rect.left, y: event.clientY - rect.top };
      if (svg) {
        svg.setAttribute("viewBox", "0 0 " + rect.width + " " + rect.height);
      }
      paintLines();
    }, { passive: true });

    document.addEventListener("pointerup", finishPattern);
    document.addEventListener("pointercancel", finishPattern);
  }

  window.showPattern = function () {
    const login = document.getElementById("login");
    const section = document.getElementById("pattern");
    if (login) login.classList.add("hidden");
    if (section) section.classList.remove("hidden");
    firstPattern = null;
    message(VaultSecurity.isPatternConfigured()
      ? "اپنا محفوظ Pattern بنائیں۔"
      : "نیا Pattern بنانے کے لیے 4 سے 9 نقطے جوڑیں۔");
  };

  window.showLogin = function () {
    const section = document.getElementById("pattern");
    const login = document.getElementById("login");
    if (section) section.classList.add("hidden");
    if (login) login.classList.remove("hidden");
    firstPattern = null;
    selected = [];
    paintDots();
  };

  // Replaces the old demonstration alert; actual pattern handling is above.
  window.patternInfo = function () {
    message("نقطوں کو انگلی یا ماؤس سے جوڑ کر Pattern بنائیں۔");
  };

  document.addEventListener("DOMContentLoaded", () => {
    const setup = document.getElementById("setup");
    const login = document.getElementById("login");
    if (setup && login) {
      if (VaultSecurity.isPinConfigured()) {
        setup.classList.add("hidden");
        login.classList.remove("hidden");
      } else {
        setup.classList.remove("hidden");
        login.classList.add("hidden");
      }
    }
    setupPatternUI();
  });
})();
