import { describe, expect, it } from 'vitest'

import type { FlightResponse } from '@/api/types'
import { manageBlocker } from './manage-booking'

const flight = { id: 'f1', flightNumber: 'SK100', status: 'SCHEDULED' } as FlightResponse

describe('manageBlocker', () => {
  it('lets a confirmed booking on a flight that still flies change its seat and bags', () => {
    expect(manageBlocker({ status: 'CONFIRMED', flight })).toBeNull()
  })

  it('lets a checked-in booking through (its seat is final, the picker says so)', () => {
    expect(manageBlocker({ status: 'CHECKED_IN', flight })).toBeNull()
  })

  it('stops a cancelled booking', () => {
    expect(manageBlocker({ status: 'CANCELLED', flight })).toMatch(/cancelled/)
  })

  it('stops a booking that is not confirmed yet', () => {
    expect(manageBlocker({ status: 'PENDING', flight })).toMatch(/isn’t confirmed/)
  })

  it('stops a booking whose flight could not be read', () => {
    expect(manageBlocker({ status: 'CONFIRMED', flight: null })).toMatch(/unavailable/)
  })

  it('stops a booking on a cancelled flight and points the passenger to cancelling it for a refund', () => {
    const blocker = manageBlocker({ status: 'CONFIRMED', flight: { ...flight, status: 'CANCELLED' } })
    expect(blocker).toMatch(/flight was cancelled/)
    expect(blocker).toMatch(/cancel (this|the) booking/i)
    expect(blocker).toMatch(/refund/)
  })
})
