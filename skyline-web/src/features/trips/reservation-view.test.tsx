import { QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { describe, expect, it } from 'vitest'

import type { ReservationResponse } from '@/api/types'
import { createQueryClient } from '@/app/query-client'
import { setTokens } from '@/auth/auth-store'
import { fakeAuth, makeFlight, makeReservation } from '@/test/fixtures'
import { TripActions } from './reservation-view'

function renderActions(reservation: ReservationResponse) {
  setTokens(fakeAuth('refresh-token'))
  const client = createQueryClient()
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <TripActions reservation={reservation} />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('TripActions', () => {
  it('offers to cancel a confirmed booking left on a cancelled flight for a full add-on refund, without seat and bags', async () => {
    renderActions(makeReservation({ flight: makeFlight({ status: 'CANCELLED' }) }))

    expect(screen.queryByRole('button', { name: 'Seat and bags' })).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel booking' }))

    expect(await screen.findByText(/every add-on is refunded/i)).toBeInTheDocument()
    expect(screen.queryByText(/Your seat will be released/)).not.toBeInTheDocument()
  })

  it('keeps the usual refund terms for a flight that still flies', async () => {
    renderActions(makeReservation())

    expect(screen.getByRole('button', { name: 'Seat and bags' })).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Cancel booking' }))

    expect(await screen.findByText(/Your seat will be released/)).toBeInTheDocument()
  })
})
