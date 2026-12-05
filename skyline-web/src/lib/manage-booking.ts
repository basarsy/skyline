import type { ReservationResponse } from '@/api/types'

/**
 * Why a booking's seat and bags can't be changed (manage booking), or null when they can. Guidance only: the
 * server decides, and its refusals are shown as returned.
 */
export function manageBlocker(reservation: Pick<ReservationResponse, 'status' | 'flight'>): string | null {
  if (reservation.status === 'CANCELLED') return 'This booking was cancelled, so its seat and bags can’t be changed.'
  if (reservation.status !== 'CONFIRMED' && reservation.status !== 'CHECKED_IN') {
    return 'This booking isn’t confirmed yet, so its seat and bags can’t be changed.'
  }
  if (!reservation.flight) return 'Flight details are unavailable right now. Please retry in a moment.'
  if (reservation.flight.status === 'CANCELLED') {
    return reservation.status === 'CONFIRMED'
      ? 'This flight was cancelled. Cancel this booking to get every add-on refunded.'
      : 'This flight was cancelled.'
  }
  return null
}
