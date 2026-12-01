import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '@/i18n/config'
import { DevicesPage } from '@/routes/DevicesPage'
import type { Device } from '@/types/api'

const toastMock = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))
vi.mock('react-hot-toast', () => ({ default: toastMock }))

const devices: Device[] = [
  {
    id: 7,
    name: 'Living room TV',
    kind: 'tv',
    owner_username: 'alice',
    requested_at: '2026-12-01T10:00:00Z',
    request_ip: '10.0.0.5',
    confirmed_at: '2026-12-01T10:01:00Z',
    last_used_at: null,
  },
  {
    id: 3,
    name: 'Pixel 8',
    kind: 'phone',
    owner_username: 'bob',
    requested_at: '2026-11-20T09:00:00Z',
    request_ip: '10.0.0.9',
    confirmed_at: '2026-11-20T09:00:00Z',
    last_used_at: '2026-11-30T18:00:00Z',
  },
]

interface FakeResponse {
  ok: boolean
  status: number
  headers: { get: (name: string) => string | null }
  json: () => Promise<unknown>
  text: () => Promise<string>
}

function jsonResponse(status: number, body?: unknown): FakeResponse {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: {
      get: (name) => (name.toLowerCase() === 'content-type' && body !== undefined ? 'application/json' : null),
    },
    json: async () => body,
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
  }
}

interface Call {
  url: string
  method: string
  body: unknown
  headers: Headers
}

let calls: Call[]
let confirmResponse: FakeResponse

beforeAll(async () => {
  await i18n.changeLanguage('en')
})

beforeEach(() => {
  calls = []
  toastMock.success.mockReset()
  toastMock.error.mockReset()
  confirmResponse = jsonResponse(200, { device_name: 'Living room TV', device_kind: 'tv' })
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      const method = (init.method || 'GET').toUpperCase()
      calls.push({
        url,
        method,
        body: init.body ? JSON.parse(String(init.body)) : undefined,
        headers: new Headers(init.headers),
      })
      if (url === '/api/v1/devices' && method === 'GET') return jsonResponse(200, devices)
      if (url === '/api/v1/auth/pairings/confirm' && method === 'POST') return confirmResponse
      if (url.startsWith('/api/v1/devices/') && method === 'DELETE') return jsonResponse(204)
      return jsonResponse(500, { detail: 'unexpected request' })
    }),
  )
})

afterEach(() => {
  vi.unstubAllGlobals()
})

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <DevicesPage />
    </QueryClientProvider>,
  )
}

describe('DevicesPage', () => {
  it('lists all family devices with owner and request info', async () => {
    renderPage()
    expect(await screen.findByText('Living room TV')).toBeInTheDocument()
    expect(screen.getByText('Pixel 8')).toBeInTheDocument()
    expect(screen.getByText(/from 10\.0\.0\.5$/)).toBeInTheDocument()
    expect(screen.getByText(/^alice, /)).toBeInTheDocument()
    expect(screen.getByText(/^bob, /)).toBeInTheDocument()
    expect(screen.getByText('never')).toBeInTheDocument()
  })

  it('confirms a pairing code and shows the device name', async () => {
    renderPage()
    await screen.findByText('Pixel 8')
    const connect = screen.getByRole('button', { name: 'Connect' })
    expect(connect).toBeDisabled()

    fireEvent.change(screen.getByLabelText('Code'), { target: { value: '12a3456' } })
    expect(screen.getByLabelText('Code')).toHaveValue('123456')
    fireEvent.click(connect)

    await waitFor(() => expect(toastMock.success).toHaveBeenCalledWith('Connected: Living room TV'))
    const call = calls.find((c) => c.url === '/api/v1/auth/pairings/confirm')
    expect(call?.method).toBe('POST')
    expect(call?.body).toEqual({ code: '123456' })
    expect(call?.headers.get('X-Requested-With')).toBe('fetch')
    expect(screen.getByLabelText('Code')).toHaveValue('')
  })

  it('explains an unknown or expired code', async () => {
    confirmResponse = jsonResponse(404, { detail: 'Pairing code not found' })
    renderPage()
    await screen.findByText('Pixel 8')
    fireEvent.change(screen.getByLabelText('Code'), { target: { value: '000000' } })
    fireEvent.click(screen.getByRole('button', { name: 'Connect' }))
    await waitFor(() =>
      expect(toastMock.error).toHaveBeenCalledWith('Code not found or expired. Check the TV for a new code.'),
    )
  })

  it('links the TV app APK next to the pairing form', async () => {
    renderPage()
    await screen.findByText('Pixel 8')
    const link = screen.getByRole('link', { name: 'Download the TV app (APK)' })
    expect(link).toHaveAttribute('href', '/android/family-archive-tv.apk')
    expect(link).toHaveAttribute('download')
  })

  it('revokes a device only after confirmation', async () => {
    renderPage()
    await screen.findByText('Living room TV')
    fireEvent.click(screen.getAllByRole('button', { name: 'Revoke' })[0])

    expect(screen.getByText('Revoke device?')).toBeInTheDocument()
    expect(calls.some((c) => c.method === 'DELETE')).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Yes, revoke' }))
    await waitFor(() =>
      expect(calls.some((c) => c.method === 'DELETE' && c.url === '/api/v1/devices/7')).toBe(true),
    )
    await waitFor(() => expect(toastMock.success).toHaveBeenCalledWith('Device revoked'))
  })
})
