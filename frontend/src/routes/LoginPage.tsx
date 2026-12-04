import { useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { QRCodeSVG } from 'qrcode.react'
import { authApi } from '@/api/auth'
import { HttpError } from '@/api/client'
import { PHONE_APK_URL, TV_APK_URL } from '@/lib/apk'

const androidApps = [
  { path: PHONE_APK_URL, label: 'navigation.androidApp' },
  { path: TV_APK_URL, label: 'navigation.tvApp' },
] as const

function AndroidDownloads() {
  const { t } = useTranslation()
  const { data: available = [] } = useQuery({
    queryKey: ['public-android-downloads'],
    retry: false,
    queryFn: async ({ signal }) => {
      const checks = await Promise.all(androidApps.map(async ({ path }) => {
        try {
          const response = await fetch(path, { method: 'HEAD', credentials: 'omit', signal })
          return response.ok &&
            response.headers.get('Content-Type')?.split(';')[0] === 'application/vnd.android.package-archive'
        } catch {
          return false
        }
      }))
      return androidApps.filter((_, index) => checks[index])
    },
  })

  if (!available.length) return null

  return (
    <section className="mt-5 space-y-3 border-t border-surface-strong pt-5 text-center" aria-labelledby="android-downloads">
      <h2 id="android-downloads" className="text-sm font-semibold text-ink">{t('auth.appDownloads')}</h2>
      <div className="flex flex-wrap justify-center gap-4">
        {available.map(({ path, label }) => (
          <a key={path} href={path} download className="flex w-28 flex-col items-center gap-2 text-sm text-accent underline">
            <QRCodeSVG value={new URL(path, window.location.origin).href} size={112} marginSize={4} aria-hidden="true" />
            {t(label)}
          </a>
        ))}
      </div>
    </section>
  )
}

export function LoginPage() {
  const { t } = useTranslation()
  const nav = useNavigate()
  const [params] = useSearchParams()
  const qc = useQueryClient()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')

  const login = useMutation({
    mutationFn: () => authApi.login(username, password),
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['me'] })
      nav(params.get('redirect') || '/folder/1', { replace: true })
    },
    onError: (e) => {
      setError(e instanceof HttpError && e.status === 401 ? t('backend.invalidCredentials') : t('common.error'))
    },
  })

  return (
    <div className="flex min-h-screen items-center justify-center bg-canvas bg-[radial-gradient(60%_50%_at_50%_0%,rgb(var(--accent)/.18),transparent)] p-4">
      <main className="w-full max-w-sm animate-pop rounded-xl2 border border-surface-strong bg-surface p-8 shadow-lift">
        <form
          className="space-y-5"
          onSubmit={(e) => { e.preventDefault(); login.mutate() }}
        >
          <h1 className="text-xl font-semibold tracking-tight text-ink">{t('common.appName')}</h1>
          {error && <p className="text-sm text-red-500">{error}</p>}
          <div className="space-y-1">
            <label className="text-sm text-ink-muted">{t('auth.username')}</label>
            <input
              className="input"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              autoComplete="username"
            />
          </div>
          <div className="space-y-1">
            <label className="text-sm text-ink-muted">{t('auth.password')}</label>
            <input
              type="password"
              className="input"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              autoComplete="current-password"
            />
          </div>
          <button
            type="submit"
            disabled={login.isPending}
            className="btn-primary w-full py-2.5"
          >
            {login.isPending ? t('common.loading') : t('auth.login')}
          </button>
        </form>
        <AndroidDownloads />
      </main>
    </div>
  )
}
