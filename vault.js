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
          await VaultMedia.unlockWithPattern(attempt);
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
    const vault = document.getElementById("privateVault");
    const section = document.getElementById("pattern");
    if (login) login.classList.add("hidden");
    if (vault) vault.classList.add("hidden");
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


  // AES-GCM media encryption. The master key is wrapped separately by PIN and Pattern.
  const MEDIA_KEY_WRAPPER_PIN = "calcsafe_media_key_pin";
  const MEDIA_KEY_WRAPPER_PATTERN = "calcsafe_media_key_pattern";
  let unlockedMediaKey = null;
  let unlockedMasterBytes = null;

  function fromHex(hex) {
    if (typeof hex !== "string" || !/^(?:[0-9a-f]{2})+$/i.test(hex)) {
      throw new Error("Stored security data is invalid.");
    }
    return new Uint8Array(hex.match(/.{2}/g).map(x => parseInt(x, 16)));
  }

  function bytesToBase64(bytes) {
    let binary = "";
    for (const byte of bytes) binary += String.fromCharCode(byte);
    return btoa(binary);
  }

  function base64ToBytes(value) {
    const binary = atob(value);
    return Uint8Array.from(binary, char => char.charCodeAt(0));
  }

  async function deriveMediaWrappingKey(secret, saltHex) {
    if (!globalThis.crypto || !crypto.subtle) {
      throw new Error("محفوظ Encryption کے لیے Secure HTTPS ضروری ہے۔");
    }
    const material = await crypto.subtle.importKey(
      "raw", new TextEncoder().encode(secret), "PBKDF2", false, ["deriveKey"]
    );
    return crypto.subtle.deriveKey({
      name: "PBKDF2",
      salt: fromHex(saltHex),
      iterations: 310000,
      hash: "SHA-256"
    }, material, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
  }

  async function wrapMediaMasterKey(secret, saltStorageKey, wrapperStorageKey) {
    if (!unlockedMasterBytes) throw new Error("پہلے PIN سے Vault کھولیں۔");
    const saltHex = localStorage.getItem(saltStorageKey);
    if (!saltHex) throw new Error("اس لاک کی معلومات موجود نہیں۔");
    const wrappingKey = await deriveMediaWrappingKey(secret, saltHex);
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const encrypted = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv },
      wrappingKey,
      unlockedMasterBytes
    );
    localStorage.setItem(wrapperStorageKey, JSON.stringify({
      iv: bytesToBase64(iv),
      data: bytesToBase64(new Uint8Array(encrypted))
    }));
  }

  async function unwrapMediaMasterKey(secret, saltStorageKey, wrapperStorageKey) {
    const saltHex = localStorage.getItem(saltStorageKey);
    const saved = localStorage.getItem(wrapperStorageKey);
    if (!saltHex || !saved) return false;
    try {
      const wrapper = JSON.parse(saved);
      const wrappingKey = await deriveMediaWrappingKey(secret, saltHex);
      const raw = await crypto.subtle.decrypt(
        { name: "AES-GCM", iv: base64ToBytes(wrapper.iv) },
        wrappingKey,
        base64ToBytes(wrapper.data)
      );
      unlockedMasterBytes = new Uint8Array(raw);
      unlockedMediaKey = await crypto.subtle.importKey(
        "raw", unlockedMasterBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]
      );
      return true;
    } catch (_) {
      unlockedMasterBytes = null;
      unlockedMediaKey = null;
      throw new Error("Encryption key نہیں کھلی۔ پہلے PIN سے کوشش کریں۔");
    }
  }

  async function encryptMediaBlob(blob) {
    if (!unlockedMediaKey) throw new Error("پہلے PIN یا Pattern سے Vault کھولیں۔");
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const clearBytes = await blob.arrayBuffer();
    const encrypted = await crypto.subtle.encrypt(
      { name: "AES-GCM", iv }, unlockedMediaKey, clearBytes
    );
    return {
      blob: new Blob([encrypted], { type: "application/octet-stream" }),
      iv: bytesToBase64(iv),
      encrypted: true
    };
  }

  async function decryptMediaBlob(item) {
    if (!item.encrypted) return item.blob; // one-time migration for old prototype files
    if (!unlockedMediaKey) throw new Error("پہلے PIN یا Pattern سے Vault کھولیں۔");
    try {
      const clear = await crypto.subtle.decrypt(
        { name: "AES-GCM", iv: base64ToBytes(item.iv) },
        unlockedMediaKey,
        await item.blob.arrayBuffer()
      );
      return new Blob([clear], { type: item.type || "application/octet-stream" });
    } catch (_) {
      throw new Error("فائل کی Encryption key درست نہیں؛ فائل نہیں کھل سکی۔");
    }
  }

  async function migrateOldMediaToEncryption() {
    const db = await openMediaDb();
    const items = await new Promise((resolve, reject) => {
      const tx = db.transaction(MEDIA_STORE_NAME, "readonly");
      const req = tx.objectStore(MEDIA_STORE_NAME).getAll();
      req.onsuccess = () => resolve(req.result || []);
      req.onerror = () => reject(new Error("پرانے میڈیا کی فہرست نہیں پڑھی جا سکی۔"));
    });
    for (const item of items) {
      if (item.encrypted) continue;
      const secured = await encryptMediaBlob(item.blob);
      await new Promise((resolve, reject) => {
        const tx = db.transaction(MEDIA_STORE_NAME, "readwrite");
        tx.objectStore(MEDIA_STORE_NAME).put({
          ...item,
          blob: secured.blob,
          iv: secured.iv,
          encrypted: true
        });
        tx.oncomplete = resolve;
        tx.onerror = () => reject(new Error("پرانا میڈیا Encrypt نہیں ہو سکا۔"));
      });
    }
  }

  async function unlockMediaWithPin(pin) {
    if (localStorage.getItem(MEDIA_KEY_WRAPPER_PIN)) {
      await unwrapMediaMasterKey(pin, "calcsafe_vault_salt", MEDIA_KEY_WRAPPER_PIN);
      await migrateOldMediaToEncryption();
    } else if (localStorage.getItem(MEDIA_KEY_WRAPPER_PATTERN) && unlockedMasterBytes) {
      await wrapMediaMasterKey(pin, "calcsafe_vault_salt", MEDIA_KEY_WRAPPER_PIN);
    } else if (!localStorage.getItem(MEDIA_KEY_WRAPPER_PATTERN)) {
      unlockedMasterBytes = crypto.getRandomValues(new Uint8Array(32));
      unlockedMediaKey = await crypto.subtle.importKey(
        "raw", unlockedMasterBytes, { name: "AES-GCM" }, false, ["encrypt", "decrypt"]
      );
      await wrapMediaMasterKey(pin, "calcsafe_vault_salt", MEDIA_KEY_WRAPPER_PIN);
      await migrateOldMediaToEncryption();
    } else {
      throw new Error("پہلے محفوظ Pattern سے ایک بار کھولیں، یا Pattern دوبارہ سیٹ کریں۔");
    }
  }

  async function unlockMediaWithPattern(pattern) {
    const secret = pattern.join("-");
    if (localStorage.getItem(MEDIA_KEY_WRAPPER_PATTERN)) {
      await unwrapMediaMasterKey(secret, "calcsafe_vault_pattern_salt", MEDIA_KEY_WRAPPER_PATTERN);
    } else if (unlockedMasterBytes) {
      await wrapMediaMasterKey(secret, "calcsafe_vault_pattern_salt", MEDIA_KEY_WRAPPER_PATTERN);
    } else {
      throw new Error("Pattern کی پہلی بار ترتیب کے لیے پہلے PIN سے Vault کھولیں۔");
    }
  }

  function lockMedia() {
    unlockedMediaKey = null;
    if (unlockedMasterBytes) unlockedMasterBytes.fill(0);
    unlockedMasterBytes = null;
  }

  window.VaultMedia = Object.freeze({
    unlockWithPin: unlockMediaWithPin,
    unlockWithPattern: unlockMediaWithPattern,
    lock: lockMedia
  });

  // Persistent browser media storage (IndexedDB). Media records are AES-GCM encrypted.
  const MEDIA_DB_NAME = "calcsafe-vault-media";
  const MEDIA_STORE_NAME = "media";
  let mediaDbPromise = null;
  const activeObjectUrls = new Set();

  function openMediaDb() {
    if (!("indexedDB" in window)) {
      return Promise.reject(new Error("اس براؤزر میں مستقل فائل اسٹوریج دستیاب نہیں۔"));
    }
    if (mediaDbPromise) return mediaDbPromise;
    mediaDbPromise = new Promise((resolve, reject) => {
      const request = indexedDB.open(MEDIA_DB_NAME, 1);
      request.onupgradeneeded = () => {
        const db = request.result;
        if (!db.objectStoreNames.contains(MEDIA_STORE_NAME)) {
          const store = db.createObjectStore(MEDIA_STORE_NAME, { keyPath: "id", autoIncrement: true });
          store.createIndex("addedAt", "addedAt", { unique: false });
        }
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => {
        mediaDbPromise = null;
        reject(new Error("فائل اسٹوریج نہیں کھل سکا۔"));
      };
      request.onblocked = () => {
        mediaDbPromise = null;
        reject(new Error("فائل اسٹوریج مصروف ہے۔ صفحہ دوبارہ کھولیں۔"));
      };
    });
    return mediaDbPromise;
  }

  async function saveMediaFiles(files) {
    if (!unlockedMediaKey) throw new Error("پہلے PIN یا Pattern سے Vault کھولیں۔");
    const db = await openMediaDb();
    const records = [];
    for (const file of files) {
      if (!file || (!file.type.startsWith("image/") && !file.type.startsWith("video/"))) continue;
      const secured = await encryptMediaBlob(file);
      records.push({
        name: file.name, type: file.type, size: file.size,
        blob: secured.blob, iv: secured.iv, encrypted: true, addedAt: Date.now()
      });
    }
    return new Promise((resolve, reject) => {
      const tx = db.transaction(MEDIA_STORE_NAME, "readwrite");
      const store = tx.objectStore(MEDIA_STORE_NAME);
      for (const record of records) store.add(record);
      tx.oncomplete = resolve;
      tx.onerror = () => reject(new Error("منتخب فائلیں محفوظ نہیں ہو سکیں۔"));
      tx.onabort = () => reject(new Error("فائل محفوظ کرنے کا عمل منسوخ ہوگیا۔"));
    });
  }

  async function getSavedMedia() {
    const db = await openMediaDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(MEDIA_STORE_NAME, "readonly");
      const request = tx.objectStore(MEDIA_STORE_NAME).getAll();
      request.onsuccess = () => resolve(request.result || []);
      request.onerror = () => reject(new Error("محفوظ فائلیں نہیں پڑھی جا سکیں۔"));
    });
  }

  async function deleteSavedMedia(id) {
    const db = await openMediaDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(MEDIA_STORE_NAME, "readwrite");
      tx.objectStore(MEDIA_STORE_NAME).delete(id);
      tx.oncomplete = resolve;
      tx.onerror = () => reject(new Error("فائل حذف نہیں ہو سکی۔"));
    });
  }

  function clearMediaPreviews() {
    for (const url of activeObjectUrls) URL.revokeObjectURL(url);
    activeObjectUrls.clear();
    const gallery = document.getElementById("gallery");
    if (gallery) gallery.innerHTML = "";
  }

  async function renderSavedMedia() {
    const gallery = document.getElementById("gallery");
    const messageEl = document.getElementById("galleryMessage");
    if (!gallery) return;
    clearMediaPreviews();
    try {
      const items = await getSavedMedia();
      if (!items.length) {
        if (messageEl) messageEl.textContent = "ابھی کوئی فائل محفوظ نہیں۔";
        return;
      }
      for (const item of items) {
        const card = document.createElement("div");
        card.style.minWidth = "0";
        const clearBlob = await decryptMediaBlob(item);
        const url = URL.createObjectURL(clearBlob);
        activeObjectUrls.add(url);
        const media = document.createElement(item.type.startsWith("video/") ? "video" : "img");
        media.src = url;
        media.style.width = "100%";
        media.style.borderRadius = "10px";
        if (media.tagName === "VIDEO") {
          media.controls = true;
          media.playsInline = true;
          media.preload = "metadata";
        } else {
          media.alt = item.name || "Saved photo";
          media.style.cursor = "zoom-in";
          media.addEventListener("click", async () => {
            try {
              if (media.requestFullscreen) await media.requestFullscreen();
              else window.open(url, "_blank");
            } catch (_) {
              window.open(url, "_blank");
            }
          });
        }
        const name = document.createElement("p");
        name.className = "small";
        name.textContent = item.name || "File";
        const remove = document.createElement("button");
        remove.type = "button";
        remove.className = "secondary";
        remove.textContent = "حذف کریں";
        remove.addEventListener("click", async () => {
          if (!window.confirm("کیا آپ یہ فائل حذف کرنا چاہتے ہیں؟")) return;
          try {
            await deleteSavedMedia(item.id);
            await renderSavedMedia();
          } catch (error) {
            if (messageEl) messageEl.textContent = error.message;
          }
        });
        card.append(media, name, remove);
        gallery.appendChild(card);
      }
      if (messageEl) {
        messageEl.textContent = "فائلیں AES-GCM Encryption کے ساتھ اس براؤزر میں محفوظ ہیں۔";
      }
    } catch (error) {
      if (messageEl) messageEl.textContent = error.message || "فائلیں لوڈ نہیں ہو سکیں۔";
    }
  }

  // Replace the temporary preview-only handler with IndexedDB persistence.
  window.previewFiles = async function () {
    const picker = document.getElementById("filePicker");
    const messageEl = document.getElementById("galleryMessage");
    const files = picker ? Array.from(picker.files || []) : [];
    if (!files.length) {
      if (messageEl) messageEl.textContent = "پہلے فائل منتخب کریں۔";
      return;
    }
    try {
      if (messageEl) messageEl.textContent = "فائلیں محفوظ ہو رہی ہیں...";
      await saveMediaFiles(files);
      if (picker) picker.value = "";
      await renderSavedMedia();
    } catch (error) {
      if (messageEl) messageEl.textContent = error.message || "فائلیں محفوظ نہیں ہو سکیں۔";
    }
  };

  // Load saved media whenever the private gallery becomes visible.
  function watchVaultVisibility() {
    const vault = document.getElementById("privateVault");
    if (!vault) return;
    const observer = new MutationObserver(() => {
      if (!vault.classList.contains("hidden")) renderSavedMedia();
      else clearMediaPreviews();
    });
    observer.observe(vault, { attributes: true, attributeFilter: ["class"] });
  }

  // Replaces the old demonstration alert; actual pattern handling is above.
  window.patternInfo = function () {
    message("نقطوں کو انگلی یا ماؤس سے جوڑ کر Pattern بنائیں۔");
  };

  function initializeVaultPage() {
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
    watchVaultVisibility();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", initializeVaultPage, { once: true });
  } else {
    initializeVaultPage();
  }
})();
