import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, beforeAll, expect, it, vi } from 'vitest'
import i18n from '@/i18n/config'
import { LoginPage } from '@/routes/LoginPage'

const phone = '/android/family-archive-uploader.apk'
const tv = '/android/family-archive-tv.apk'

beforeAll(async () => {
  await i18n.changeLanguage('en')
})

afterEach(() => {
  vi.unstubAllGlobals()
})

function renderLogin(available: string[]) {
  vi.stubGlobal('fetch', async (url: string, init?: RequestInit) => {
    if (init?.method !== 'HEAD' || init.credentials !== 'omit') {
      throw new Error('Expected an unauthenticated HEAD request')
    }
    return new Response(null, {
      status: 200,
      headers: { 'Content-Type': available.includes(url) ? 'application/vnd.android.package-archive' : 'text/html' },
    })
  })
  const client = new QueryClient()
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}>
        <LoginPage />
      </MemoryRouter>
    </QueryClientProvider>,
  )
}

it('offers a separate APK link and QR code for each app on the public login page', async () => {
  renderLogin([phone, tv])

  const phoneLink = await screen.findByRole('link', { name: 'Download Android app' })
  const tvLink = screen.getByRole('link', { name: 'Download Android TV app' })
  expect(phoneLink).toHaveAttribute('href', phone)
  expect(tvLink).toHaveAttribute('href', tv)
  for (const link of [phoneLink, tvLink]) expect(link).toHaveAttribute('download')
  expect(phoneLink.querySelector('svg')).toBeInTheDocument()
  expect(tvLink.querySelector('svg')).toBeInTheDocument()
})

it('does not advertise a missing APK when the server returns a fallback page', async () => {
  renderLogin([tv])

  await screen.findByRole('link', { name: 'Download Android TV app' })
  expect(screen.queryByRole('link', { name: 'Download Android app' })).not.toBeInTheDocument()
})
