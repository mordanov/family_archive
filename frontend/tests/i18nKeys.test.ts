import { describe, expect, it } from 'vitest'
import en from '@/locales/en.json'
import ru from '@/locales/ru.json'

const PLURAL = /_(zero|one|two|few|many|other)$/

function keys(obj: Record<string, unknown>, prefix = ''): Set<string> {
  const out = new Set<string>()
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix + k
    if (v && typeof v === 'object') keys(v as Record<string, unknown>, key + '.').forEach((x) => out.add(x))
    else out.add(key.replace(PLURAL, ''))
  }
  return out
}

const SOURCES = import.meta.glob<string>('../src/**/*.{ts,tsx}', { query: '?raw', import: 'default', eager: true })

function usedKeys(): Set<string> {
  const used = new Set<string>()
  for (const text of Object.values(SOURCES)) {
    for (const m of text.matchAll(/\bt\(\s*['"]([\w-]+(?:\.[\w-]+)+)['"]/g)) used.add(m[1])
  }
  return used
}

describe('i18n keys', () => {
  const used = usedKeys()

  it('finds the source files', () => {
    expect(used.size).toBeGreaterThan(50)
  })

  it.each([['en', en], ['ru', ru]] as const)('every key used in src exists in %s', (_, bundle) => {
    const available = keys(bundle as Record<string, unknown>)
    expect([...used].filter((k) => !available.has(k))).toEqual([])
  })

  it('en and ru have the same keys', () => {
    expect([...keys(en)].sort()).toEqual([...keys(ru)].sort())
  })
})
