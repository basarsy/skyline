import { describe, expect, it } from 'vitest'

import { safeNext } from './session'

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
