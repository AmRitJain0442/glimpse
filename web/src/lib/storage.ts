// localStorage can throw (private windows, blocked site data, sandboxed
// previews), so every access goes through these helpers and fails quietly.
// Only per-visitor display preferences are ever stored.

export function readPref(key: string): string | null {
  try {
    return window.localStorage.getItem(key);
  } catch {
    return null;
  }
}

export function writePref(key: string, value: string | null): void {
  try {
    if (value === null) window.localStorage.removeItem(key);
    else window.localStorage.setItem(key, value);
  } catch {
    // Preference simply isn't remembered; the page still works.
  }
}
