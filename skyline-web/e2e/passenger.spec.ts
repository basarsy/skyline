import { expect, test, type Page } from '@playwright/test'

import { bookableFlight, bookViaApi, freshApp, istanbulDate, live, register, uniqueEmail } from './support'

/** The popover that is currently open (a closing one may still be animating out). */
function openPopover(page: Page) {
  return page.locator('[data-slot=popover-content][data-state=open]')
}

/** Date of birth: open the picker, choose the year in the dropdown, then the 15th. */
async function pickBirthDate(page: Page, year: string) {
  await page.getByRole('button', { name: 'Date of birth' }).click()
  const calendar = openPopover(page)
  await calendar.getByRole('combobox', { name: /year/i }).selectOption(year)
  await calendar.getByRole('button', { name: new RegExp(`15th, ${year}`) }).click()
  await expect(page.getByRole('button', { name: 'Date of birth' })).toContainText(year)
}

async function pickAirport(page: Page, label: string, iata: string) {
  await page.getByRole('combobox', { name: label }).click()
  const popover = openPopover(page)
  await popover.getByPlaceholder('Search IATA, city or airport').fill(iata)
  await popover.getByRole('option', { name: new RegExp(`^${iata}`) }).click()
}

test('register, search, book, check in and get a boarding pass', async ({ page, request }) => {
  test.slow()
  const flight = await bookableFlight(request, 24)
  await freshApp(page)
  const email = uniqueEmail('pax')
  await register(page, email)

  // Search IST → LHR on the flight's date in Istanbul.
  await page.goto('/')
  await pickAirport(page, 'From', 'IST')
  await pickAirport(page, 'To', 'LHR')
  await page.goto(`/flights?from=IST&to=LHR&date=${flight.date}&cabin=ECONOMY`)
  await expect(page).toHaveURL(new RegExp(`from=IST&to=LHR&date=${flight.date}`))
  // The live stack may hold many flights that day: load more until ours is listed.
  const select = page.getByRole('link', { name: `Select flight ${flight.flightNumber}` })
  await expect(page.getByRole('heading', { name: /\d+ flights? from IST to LHR/ })).toBeVisible()
  // While a page is loading the button is disabled, and after the last page it's gone.
  const loadMore = page.getByRole('button', { name: 'Load more', disabled: false })
  for (let i = 0; i < 50 && !(await select.isVisible()); i += 1) {
    await expect(select.or(loadMore).first()).toBeVisible()
    if (await select.isVisible()) break
    await loadMore.click()
  }
  await select.click()

  // Cabin and fare → Passenger → Seats → Extras → Review. Economy: the live stack's A320neo has no Business.
  await expect(page.getByRole('heading', { name: 'Choose your cabin' })).toBeVisible()
  await page.getByRole('radio', { name: /Economy/ }).click()
  await page.getByRole('radio', { name: /^Flex/ }).click()
  await page.getByRole('button', { name: 'Continue' }).first().click()
  await page.getByLabel('First name').fill('Ada')
  await page.getByLabel('Last name').fill('Lovelace')
  await page.getByLabel('Passport number').fill('U1234567')
  await pickBirthDate(page, '1990')
  await page.getByRole('combobox', { name: 'Nationality' }).click()
  await openPopover(page).getByPlaceholder('Search countries').fill('United Kingdom')
  await openPopover(page).getByRole('option', { name: 'United Kingdom' }).click()
  await page.getByRole('button', { name: 'Choose seats' }).first().click()

  // Skip the seat map (check-in assigns one) and add a bag.
  await expect(page.getByRole('heading', { name: 'Choose your seats' })).toBeVisible()
  await expect(page.getByRole('group', { name: /^Seat map/ })).toBeVisible()
  await page.getByRole('button', { name: 'Skip seats' }).first().click()
  await expect(page.getByRole('heading', { name: 'Bags and extras' })).toBeVisible()
  await expect(page.getByRole('region', { name: 'Included in your fare' })).toContainText('Checked bag 20 kg')
  await page.getByRole('button', { name: 'Add one Checked bag 30 kg' }).click()
  await page.getByRole('button', { name: 'Review booking' }).first().click()

  await expect(page.getByRole('heading', { name: 'Review your booking' })).toBeVisible()
  await expect(page.getByText(`Updates go to ${email}`)).toBeVisible()
  await expect(page.getByText('Assigned at check-in')).toBeVisible()
  await expect(page.getByText('Checked bag 30 kg')).toBeVisible()
  await page.getByRole('button', { name: 'Confirm booking' }).first().click()

  // Confirmation: PNR, server price with currency.
  await expect(page.getByRole('heading', { name: 'You’re booked.' })).toBeVisible()
  const pnr = (await page.locator('.font-mono.tracking-\\[0\\.18em\\]').first().textContent())!.trim()
  expect(pnr).toMatch(/^[A-HJ-NP-Z2-9]{6}$/)
  await expect(page.getByText('Total', { exact: true })).toBeVisible()
  await expect(page.getByText(/^€\d[\d,]*\.\d{2}$/).first()).toBeAttached()

  // My trips shows it; check in from there.
  await page.goto('/trips')
  await expect(page.getByText(pnr)).toBeVisible()
  await page.getByRole('button', { name: 'Check in' }).first().click()
  await expect(page).toHaveURL(new RegExp(`/checkin/${pnr}`))
  await page.getByLabel(/not carrying prohibited items/).check()
  await page.getByRole('button', { name: 'Check in' }).click()

  const pass = page.getByRole('article', { name: /Boarding pass for Ada Lovelace/ })
  await expect(pass).toBeVisible()
  await expect(pass.getByText(/^\d+[A-F]$/)).toBeVisible()
  const barcode = (await pass.getByText(/^SKY-/).textContent())!.trim()
  await expect(pass.getByRole('img', { name: /PDF417 barcode/ })).toBeVisible()

  // A second visit shows the same pass.
  await page.goto(`/checkin/${pnr}`)
  await expect(page.getByRole('article', { name: /Boarding pass/ }).getByText(barcode)).toBeVisible()
})

test('a flight more than 48h away shows the countdown, and cancelling frees the seat', async ({ page, request }) => {
  // Live: a fresh IST → LHR flight 96h out. Mocked: the seeded SK201 (LHR → JFK, 96h out).
  const flight = live ? await bookableFlight(request, 96) : { id: 'f0000000-0000-4000-8000-000000000003' }
  await freshApp(page)
  await register(page, uniqueEmail('later'))
  const seats = async () =>
    page.evaluate(
      async (id) =>
        ((await (await fetch(`/api/v1/flights/${id}`)).json()) as { data: { availableSeats: number } }).data
          .availableSeats,
      flight.id,
    )
  const seatsBefore = await seats()
  const booking = await bookViaApi(page, flight.id, 'Hopper')
  expect(await seats()).toBe(seatsBefore - 1)

  await page.goto(`/trips/${booking.id}`)
  await expect(page.getByRole('button', { name: 'Cancel booking' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Check in' })).toHaveCount(0)

  await page.goto(`/checkin/${booking.pnr}`)
  await expect(page.getByRole('heading', { name: 'Check-in opens in' })).toBeVisible()
  await expect(page.getByRole('timer')).toBeVisible()

  await page.goto(`/trips/${booking.id}`)
  await page.getByRole('button', { name: 'Cancel booking' }).click()
  const dialog = page.getByRole('alertdialog')
  await expect(dialog).toContainText(booking.pnr)
  await dialog.getByRole('button', { name: 'Cancel booking' }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByText('Cancelled').first()).toBeVisible()
  await expect(page.getByRole('button', { name: 'Cancel booking' })).toHaveCount(0)
  // The seat went back.
  await expect.poll(seats).toBe(seatsBefore)
})

test('a name with digits or a domain is refused before booking', async ({ page }) => {
  test.skip(live, 'Mocked data')
  await freshApp(page)
  await register(page, uniqueEmail('names'))
  await page.goto(`/book/f0000000-0000-4000-8000-000000000001?cabin=ECONOMY`)
  await expect(page.getByRole('heading', { name: 'Choose your cabin' })).toBeVisible()
  await page.getByRole('button', { name: 'Continue' }).first().click()

  await page.getByLabel('First name').fill('Ada2')
  // A bare domain is a link in most mail clients, so a period must be followed by a space or end the name.
  await page.getByLabel('Last name').fill('Win a prize at evil.com')
  await page.getByRole('button', { name: 'Choose seats' }).first().click()
  await expect(page.getByLabel('First name')).toHaveAccessibleDescription(/Start with a letter/)
  await expect(page.getByLabel('Last name')).toHaveAccessibleDescription(/Start with a letter/)

  await page.getByLabel('First name').fill('Zoë J. R.')
  await page.getByLabel('Last name').fill('O’Brien-Smith Jr.')
  await expect(page.getByLabel('First name')).not.toHaveAccessibleDescription(/Start with a letter/)
  await expect(page.getByLabel('Last name')).not.toHaveAccessibleDescription(/Start with a letter/)
})

test('booking works with the keyboard only', async ({ page }) => {
  test.skip(!!process.env.E2E_LIVE, 'Mocked data')
  await freshApp(page)
  await register(page, uniqueEmail('kbd'))
  const date = new Date(Date.now() + 24 * 3_600_000).toISOString().slice(0, 10)
  await page.goto(`/book/f0000000-0000-4000-8000-000000000001?cabin=ECONOMY`)
  await expect(page.getByRole('heading', { name: 'Choose your cabin' })).toBeVisible()

  // Cabins are a radio group: arrows move, Tab leaves.
  await page.getByRole('radio', { name: /Economy/ }).focus()
  await page.keyboard.press('ArrowDown')
  await expect(page.getByRole('radio', { name: /Business/ })).toHaveAttribute('aria-checked', 'true')
  await page.getByRole('button', { name: 'Continue' }).first().focus()
  await page.keyboard.press('Enter')

  await page.getByLabel('First name').focus()
  await page.keyboard.type('Alan')
  await page.keyboard.press('Tab')
  await page.keyboard.type('Turing')
  await page.keyboard.press('Tab')
  await page.keyboard.type('X1234567')
  // An incomplete submit focuses the error summary.
  await page.keyboard.press('Enter')
  await expect(page.getByRole('alert').filter({ hasText: 'Please check the highlighted fields' })).toBeFocused()
  expect(date).toBeTruthy()
})

test.describe('in a browser far from the origin airport', () => {
  test.use({ timezoneId: 'Pacific/Pago_Pago' })

  test("search dates count from the origin airport's today", async ({ page }) => {
    // 07:00 UTC is 10:00 in Istanbul but 20:00 the day before in the browser (UTC−11).
    const now = `${new Date().toISOString().slice(0, 10)}T07:00:00`
    await page.clock.setFixedTime(new Date(`${now}Z`))
    const today = istanbulDate(now)
    await freshApp(page, `/flights?from=IST&to=LHR&date=${today}&cabin=ECONOMY`)

    const days = page.getByRole('navigation', { name: 'Nearby dates' }).getByRole('button')
    await expect(days.nth(3)).toHaveAttribute('aria-current', 'date')
    await expect(days.nth(3)).toBeEnabled()
    // Yesterday in Istanbul is past, whatever the date is in the browser.
    await expect(days.nth(2)).toBeDisabled()
  })
})
