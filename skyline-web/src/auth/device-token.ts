/**
 * Device tokens, one per account email: a login that sends the one the server returned last time is from a known
 * device, and skips the account's login delay (so someone failing on purpose with this email can't keep its owner
 * out). It is not a credential: it can't log anyone in without the password. So it lives in localStorage and,
 * unlike the session, outlives a logout.
 */
const PREFIX = 'skyline.device'

/** The server lowercases emails, so " Ada@Example.com" is the same account as "ada@example.com". */
const keyFor = (email: string) => `${PREFIX}.${email.trim().toLowerCase()}`

export function readDeviceToken(email: string): string | null {
  try {
    return localStorage.getItem(keyFor(email))
  } catch {
    return null
  }
}

export function saveDeviceToken(email: string, token: string) {
  try {
    localStorage.setItem(keyFor(email), token)
  } catch {
    // Storage unavailable: logins still work, only without skipping the delay.
  }
}
