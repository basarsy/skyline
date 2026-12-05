import { authApi } from '@/api/endpoints/auth'
import { isApiError } from '@/api/http'
import type { LoginRequest, RegisterRequest, UserResponse } from '@/api/types'
import { queryClient } from '@/app/query-client'
import { clearLastPassengers } from '@/lib/last-passenger'
import {
  clearSession,
  getAuthState,
  markAnonymous,
  onSessionEnded,
  readRefreshToken,
  refreshSession,
  revokeRefreshToken,
  setTokens,
  setUser,
} from './auth-store'
import { readDeviceToken, saveDeviceToken } from './device-token'

// However the session ended, nothing of that user's stays behind: cached responses and the booking prefill.
onSessionEnded(() => {
  queryClient.clear()
  clearLastPassengers()
})

/** Loads GET /auth/me, the source of truth for email and role. */
export async function loadCurrentUser(): Promise<UserResponse | null> {
  try {
    const me = await authApi.me()
    setUser(me)
    return me
  } catch (error) {
    // 401 here means the session is gone: the client already tried a refresh.
    if (isApiError(error) && error.status === 401) clearSession()
    return null
  }
}

let bootPromise: Promise<void> | null = null

/** On app start: restore the session from the stored refresh token, if any. Runs once. */
export function bootstrapSession(): Promise<void> {
  bootPromise ??= (async () => {
    if (!readRefreshToken()) {
      markAnonymous()
      return
    }
    if (await refreshSession()) await loadCurrentUser()
  })()
  return bootPromise
}

export async function login(credentials: LoginRequest): Promise<UserResponse | null> {
  const email = credentials.email.trim()
  const deviceToken = readDeviceToken(email) ?? undefined
  const auth = await authApi.login({ email, password: credentials.password, deviceToken })
  // The server replaces the device token on every login: the one sent is no longer valid.
  if (auth.deviceToken) saveDeviceToken(email, auth.deviceToken)
  // A different account may have been logged in in this tab: drop its cached data.
  queryClient.clear()
  setTokens(auth)
  return loadCurrentUser()
}

/** Registration doesn't log in; log in right away with the same credentials. */
export async function register(details: RegisterRequest): Promise<UserResponse | null> {
  await authApi.register({ email: details.email.trim(), password: details.password })
  return login(details)
}

/**
 * Logs out right away and revokes the refresh token on the server in the background. That call is
 * best-effort: logging out never waits for it or fails because of it.
 */
export function logout() {
  const refreshToken = readRefreshToken()
  clearSession()
  if (refreshToken) revokeRefreshToken(refreshToken)
}

export function isLoggedIn() {
  return getAuthState().status === 'authenticated'
}

/** Where a user lands after logging in. */
export function homeFor(role: UserResponse['role'] | undefined) {
  return role === 'STAFF' || role === 'ADMIN' ? '/ops/flights' : '/trips'
}

/**
 * Only same-app paths are honoured as a post-login destination (no open redirects). A backslash is refused because
 * browsers read "/\evil.com" as "//evil.com"; the origin check catches whatever else resolves off-site.
 */
export function safeNext(next: string | null | undefined): string | null {
  if (!next || !next.startsWith('/') || next.startsWith('//') || next.includes('\\')) return null
  if (new URL(next, window.location.origin).origin !== window.location.origin) return null
  if (next.startsWith('/login') || next.startsWith('/register')) return null
  return next
}
