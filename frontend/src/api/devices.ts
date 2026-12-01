import { api } from './client'
import type { Device, DeviceRole, PairingConfirmed } from '@/types/api'

export const devicesApi = {
  list: () => api<Device[]>('/devices'),
  revoke: (id: number) => api<void>(`/devices/${id}`, { method: 'DELETE' }),
  confirmPairing: (code: string, role: DeviceRole = 'family') =>
    api<PairingConfirmed>('/auth/pairings/confirm', { method: 'POST', json: { code, role } }),
}
