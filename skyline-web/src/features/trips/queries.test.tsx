import * as React from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { renderHook, waitFor } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'

import { reservationsApi } from '@/api/endpoints/reservations'
import { seatKeys } from '@/api/query-keys'
import { createQueryClient } from '@/app/query-client'
import { makeReservation } from '@/test/fixtures'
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
