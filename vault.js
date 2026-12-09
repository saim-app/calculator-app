
"use strict";

// CalcSafe Vault - Security Foundation
// This file is a starting point for secure Android integration.

const VaultSecurity = (() => {
  const STORAGE_KEY = "calcsafe_vault_pin_hash";
  const SALT_KEY = "calcsafe_vault_salt";

  async function hashPin(pin, salt) {
    const encoder = new TextEncoder();
    const keyMaterial = await crypto.subtle.importKey(
      "raw",
      encoder.encode(pin),
      "PBKDF2",
      false,
      ["deriveBits"]
    );

    const bits = await crypto.subtle.deriveBits(
      {
        name: "PBKDF2",
        salt,
        iterations: 310000,
        hash: "SHA-256"
      },
      keyMaterial,
      256
    );

    return Array.from(new Uint8Array(bits))
      .map(byte => byte.toString(16).padStart(2, "0"))
      .join("");
  }

  function getRandomSalt() {
    return crypto.getRandomValues(new Uint8Array(16));
  }

  function toHex(bytes) {
    return Array.from(bytes)
      .map(byte => byte.toString(16).padStart(2, "0"))
      .join("");
  }

  function fromHex(hex) {
    if (!/^[0-9a-f]+$/i.test(hex) || hex.length % 2 !== 0) {
      throw new Error("Invalid stored security data.");
    }

    return new Uint8Array(
      hex.match(/.{2}/g).map(byte => parseInt(byte, 16))
    );
  }

  function isSecureContextAvailable() {
    return !!(
      globalThis.crypto &&
      globalThis.crypto.subtle &&
      globalThis.crypto.getRandomValues
    );
  }

  async function createPin(pin, confirmation) {
    if (!isSecureContextAvailable()) {
      throw new Error("Secure browser connection required.");
    }

    if (!/^[0-9]{6}$/.test(pin)) {
      throw new Error("PIN must contain exactly 6 digits.");
    }

    if (pin !== confirmation) {
      throw new Error("PIN confirmation does not match.");
    }

    if (localStorage.getItem(STORAGE_KEY)) {
      throw new Error("A PIN is already configured.");
    }

    const salt = getRandomSalt();
    const hash = await hashPin(pin, salt);

    localStorage.setItem(SALT_KEY, toHex(salt));
    localStorage.setItem(STORAGE_KEY, hash);

    return true;
  }

  async function verifyPin(pin) {
    if (!isSecureContextAvailable()) {
      throw new Error("Secure browser connection required.");
    }

    if (!/^[0-9]{6}$/.test(pin)) {
      return false;
    }

    const savedHash = localStorage.getItem(STORAGE_KEY);
    const savedSalt = localStorage.getItem(SALT_KEY);

    if (!savedHash || !savedSalt) {
      return false;
    }

    const salt = fromHex(savedSalt);
    const enteredHash = await hashPin(pin, salt);

    if (enteredHash.length !== savedHash.length) {
      return false;
    }

    let difference = 0;

    for (let i = 0; i < enteredHash.length; i++) {
      difference |= enteredHash.charCodeAt(i) ^
                    savedHash.charCodeAt(i);
    }

    return difference === 0;
  }

  function isPinConfigured() {
    return !!(
      localStorage.getItem(STORAGE_KEY) &&
      localStorage.getItem(SALT_KEY)
    );
  }

  return Object.freeze({
    createPin,
    verifyPin,
    isPinConfigured
  });
})();

window.VaultSecurity = VaultSecurity;
document.addEventListener("DOMContentLoaded", () => {
  const setup = document.getElementById("setup");
  const login = document.getElementById("login");

  if (!setup || !login) return;

  if (VaultSecurity.isPinConfigured()) {
    setup.classList.add("hidden");
    login.classList.remove("hidden");
  } else {
    setup.classList.remove("hidden");
    login.classList.add("hidden");
  }
});
