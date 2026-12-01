import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import toast from 'react-hot-toast'
import { Loader2, Smartphone, Tv } from 'lucide-react'
import { devicesApi } from '@/api/devices'
import { HttpError } from '@/api/client'
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog'
import { mapErrorToI18n } from '@/i18n/errors'
import { TV_APK_URL } from '@/lib/apk'
import { formatDateTime } from '@/lib/formatters'
import type { Device, DeviceRole } from '@/types/api'

const CODE_RE = /^\d{6}$/
const ROLES: DeviceRole[] = ['family', 'guest']

function confirmErrorKey(e: unknown): string | null {
  if (!(e instanceof HttpError)) return null
  if (e.status === 404) return 'devices.codeNotFound'
  if (e.status === 422) return 'devices.guestPhone'
  if (e.status === 409) return 'devices.guestFolderMissing'
  return null
}

export function DevicesPage() {
  const { t } = useTranslation()
  const qc = useQueryClient()
  const [code, setCode] = useState('')
  const [role, setRole] = useState<DeviceRole>('family')
  const roleLabel = (r: DeviceRole) => t(r === 'guest' ? 'devices.roleGuest' : 'devices.roleFamily')
  const [toRevoke, setToRevoke] = useState<Device | null>(null)

  // The TV's token is created when it next polls (≤3 s after confirm), so keep the list fresh.
  const devices = useQuery({ queryKey: ['devices'], queryFn: devicesApi.list, refetchInterval: 5000 })

  const confirm = useMutation({
    mutationFn: (v: { code: string; role: DeviceRole }) => devicesApi.confirmPairing(v.code, v.role),
    onSuccess: (res) => {
      toast.success(t('devices.connected', { name: res.device_name, role: roleLabel(res.role) }))
      setCode('')
      qc.invalidateQueries({ queryKey: ['devices'] })
    },
    onError: (e: unknown) => {
      const key = confirmErrorKey(e)
      toast.error(key ? t(key) : mapErrorToI18n(t, e))
    },
  })

  const revoke = useMutation({
    mutationFn: (id: number) => devicesApi.revoke(id),
    onSuccess: () => {
      toast.success(t('devices.revoked'))
      qc.invalidateQueries({ queryKey: ['devices'] })
    },
    onError: (e: unknown) => toast.error(mapErrorToI18n(t, e)),
  })

  const list = devices.data ?? []

  return (
    <div className="mx-auto max-w-5xl space-y-6 p-4">
      <div>
        <h2 className="text-lg font-semibold text-ink">{t('devices.title')}</h2>
        <p className="text-xs text-ink-muted">{t('devices.subtitle')}</p>
      </div>

      <section className="space-y-2 rounded border border-surface-strong bg-surface p-4">
        <h3 className="text-sm font-semibold text-ink">{t('devices.connectTitle')}</h3>
        <p className="text-xs text-ink-muted">{t('devices.connectHint')}</p>
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault()
            if (CODE_RE.test(code)) confirm.mutate({ code, role })
          }}
        >
          <label className="flex flex-col gap-1 text-sm text-ink">
            {t('devices.codeLabel')}
            <input
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
              inputMode="numeric"
              autoComplete="one-time-code"
              placeholder="123456"
              maxLength={6}
              className="input !w-40 font-mono text-lg tracking-widest"
            />
          </label>
          <fieldset className="flex flex-col gap-1 text-sm text-ink">
            <legend className="mb-1">{t('devices.roleLabel')}</legend>
            <div className="inline-flex overflow-hidden rounded border border-surface-strong">
              {ROLES.map((r) => (
                <label
                  key={r}
                  className={`cursor-pointer px-3 py-2 ${role === r ? 'bg-accent text-white' : 'bg-surface text-ink'}`}
                >
                  <input
                    type="radio"
                    name="device-role"
                    value={r}
                    checked={role === r}
                    onChange={() => setRole(r)}
                    className="sr-only"
                  />
                  {roleLabel(r)}
                </label>
              ))}
            </div>
          </fieldset>
          <button type="submit" className="btn-primary" disabled={!CODE_RE.test(code) || confirm.isPending}>
            {t('devices.connect')}
          </button>
        </form>
        <p className="text-xs text-ink-muted">{t('devices.roleHint')}</p>
        <p className="text-xs text-ink-muted">
          <a href={TV_APK_URL} download className="text-accent underline">
            {t('devices.tvApk')}
          </a>{' '}
          — {t('devices.tvApkHint')}
        </p>
      </section>

      <section className="space-y-2">
        <h3 className="text-sm font-semibold text-ink">{t('devices.listTitle')}</h3>
        <div className="overflow-x-auto rounded border border-surface-strong bg-surface">
          {devices.isLoading ? (
            <div className="flex justify-center p-6 text-ink-muted">
              <Loader2 className="animate-spin" />
            </div>
          ) : devices.isError ? (
            <div className="p-6 text-sm text-red-600">{mapErrorToI18n(t, devices.error)}</div>
          ) : list.length === 0 ? (
            <div className="p-6 text-center text-sm text-ink-muted">{t('devices.empty')}</div>
          ) : (
            <table className="w-full text-left text-sm">
              <thead className="border-b border-surface-strong bg-surface-muted text-xs text-ink-muted">
                <tr>
                  <th className="px-3 py-2 font-medium">{t('devices.colKind')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colName')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colRole')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colRequested')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colConfirmed')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colLastUsed')}</th>
                  <th className="px-3 py-2" />
                </tr>
              </thead>
              <tbody>
                {list.map((d) => (
                  <tr key={d.id} className="border-b border-surface-strong last:border-b-0">
                    <td className="px-3 py-2 text-ink-muted">
                      {d.kind === 'tv' ? (
                        <Tv size={16} aria-label={t('devices.kindTv')} />
                      ) : (
                        <Smartphone size={16} aria-label={t('devices.kindPhone')} />
                      )}
                    </td>
                    <td className="px-3 py-2 font-medium text-ink">{d.name}</td>
                    <td className="px-3 py-2">
                      <span
                        className={`rounded px-2 py-0.5 text-xs font-medium ${
                          d.role === 'guest' ? 'bg-amber-100 text-amber-800' : 'bg-surface-muted text-ink-muted'
                        }`}
                      >
                        {roleLabel(d.role)}
                      </span>
                    </td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {t('devices.requestedFrom', { date: formatDateTime(d.requested_at), ip: d.request_ip ?? '—' })}
                    </td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {t('devices.confirmedBy', { user: d.owner_username, date: formatDateTime(d.confirmed_at) })}
                    </td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {d.last_used_at ? formatDateTime(d.last_used_at) : t('common.never')}
                    </td>
                    <td className="px-3 py-2 text-right">
                      <button className="btn-ghost text-red-600" onClick={() => setToRevoke(d)}>
                        {t('devices.revoke')}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </section>

      <ConfirmDialog
        open={toRevoke !== null}
        onClose={() => setToRevoke(null)}
        onConfirm={() => {
          if (toRevoke) revoke.mutate(toRevoke.id)
        }}
        title={t('devices.revokeTitle')}
        message={t('devices.revokeMessage', { name: toRevoke?.name ?? '' })}
        confirmText={t('devices.revokeConfirm')}
        danger
      />
    </div>
  )
}
