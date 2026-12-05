import { http } from 'msw'
import { describe, expect, it } from 'vitest'

import type { LoginRequest } from '@/api/types'
import { fakeAuth, TEST_USER } from '@/test/fixtures'
import { ok } from '@/test/handlers'
import { server } from '@/test/server'
import { login, logout, safeNext } from './session'

describe('safeNext', () => {
  it('keeps an in-app path with its query and hash', () => {
    expect(safeNext('/trips/ABC123?tab=seats#top')).toBe('/trips/ABC123?tab=seats#top')
  })

  it.each([null, undefined, '', 'trips', 'https://evil.com', '//evil.com', '/\\evil.com', '/\\/evil.com', '/a\\b'])(
    'rejects %s',
    (next) => {
      expect(safeNext(next)).toBeNull()
    },
  )

  it('never sends a user back to the login or register page', () => {
    expect(safeNext('/login?next=/trips')).toBeNull()
    expect(safeNext('/register')).toBeNull()
  })
})

describe('device tokens', () => {
  /** Records the device token each login sent, answering with a new one named after the email and the login. */
  function recordLogins() {
    const sent: (string | undefined)[] = []
    server.use(
      http.post('*/api/v1/auth/login', async ({ request }) => {
        const body = (await request.json()) as LoginRequest
        sent.push(body.deviceToken)
        return ok({ ...fakeAuth('rt'), deviceToken: `${body.email}#${sent.length}` })
      }),
      http.get('*/api/v1/auth/me', () => ok({ id: TEST_USER.userId, email: TEST_USER.sub, role: 'PASSENGER' })),
    )
    return sent
  }

  it('sends the one the server last gave for that email, whatever its case or spacing', async () => {
    const sent = recordLogins()

    await login({ email: 'ada@skyline.test', password: 'pw' })
    await login({ email: 'bob@skyline.test', password: 'pw' })
    await login({ email: ' Ada@Skyline.test ', password: 'pw' })
    await login({ email: 'ada@skyline.test', password: 'pw' })

    expect(sent).toEqual([undefined, undefined, 'ada@skyline.test#1', 'Ada@Skyline.test#3'])
  })

  it('keeps it through a logout: it skips the login delay, it is not a session', async () => {
    const sent = recordLogins()

    await login({ email: 'ada@skyline.test', password: 'pw' })
    logout()
    await login({ email: 'ada@skyline.test', password: 'pw' })

    expect(sent).toEqual([undefined, 'ada@skyline.test#1'])
  })
})
