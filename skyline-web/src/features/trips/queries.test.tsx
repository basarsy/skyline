import * as React from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

import { reservationsApi } from '@/api/endpoints/reservations'
import { seatKeys } from '@/api/query-keys'
import type { AncillaryLine } from '@/api/types'
import { createQueryClient } from '@/app/query-client'
import { setTokens } from '@/auth/auth-store'
import { makeReservation } from '@/test/fixtures'
import { db, issueSessionFor } from '@/test/handlers'
import { useCancelReservation } from './queries'

describe('useCancelReservation', () => {
  it('refreshes the seat maps too, since the cancelled seats are free again', async () => {
    vi.spyOn(reservationsApi, 'cancel').mockResolvedValue({ message: 'Cancelled' } as never)
    const client = createQueryClient()
    const invalidate = vi.spyOn(client, 'invalidateQueries')
    const wrapper = ({ children }: { children: React.ReactNode }) => (
      <QueryClientProvider client={client}>{children}</QueryClientProvider>
    )
    const { result } = renderHook(() => useCancelReservation(), { wrapper })

    result.current.mutate(makeReservation())

    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(invalidate).toHaveBeenCalledWith(expect.objectContaining({ queryKey: seatKeys.all }))
  })
})

describe('mock back-end', () => {
  it('cancels a confirmed booking left on a cancelled flight, refunding every add-on and releasing no seat', async () => {
    const flight = db.flights[0]!
    flight.status = 'CANCELLED'
    const seatsBefore = flight.availableSeats
    const line = {
      id: 'a0000000-0000-4000-8000-000000000001',
      type: 'CHECKED_BAG',
      productCode: 'CHECKED_BAG_20',
      description: 'Checked bag',
      seatNumber: null,
      quantity: 1,
      price: 40,
      channel: 'ONLINE',
      status: 'ACTIVE',
      refundable: false,
      createdAt: flight.departureTime,
    } satisfies AncillaryLine
    const reservation = makeReservation({ flight, ancillaries: [line], totalPrice: 160 })
    db.reservations.push(reservation)
    setTokens({ ...issueSessionFor('ada@skyline.test'), tokenType: 'Bearer' })

    await reservationsApi.cancel(reservation.id)

    expect(reservation.status).toBe('CANCELLED')
    expect(reservation.ancillaries?.map((l) => l.status)).toEqual(['REFUNDED'])
    expect(reservation.totalPrice).toBe(120)
    expect(flight.availableSeats).toBe(seatsBefore)
  })
})
