import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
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

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const p = join(dir, name)
    if (statSync(p).isDirectory()) return sources(p)
    return /\.tsx?$/.test(name) ? [p] : []
  })
}

function usedKeys(): Set<string> {
  const used = new Set<string>()
  for (const file of sources(join(__dirname, '../src'))) {
    for (const m of readFileSync(file, 'utf8').matchAll(/\bt\(\s*['"]([\w-]+(?:\.[\w-]+)+)['"]/g)) used.add(m[1])
  }
  return used
}

describe('i18n keys', () => {
  const used = usedKeys()

  it.each([['en', en], ['ru', ru]] as const)('every key used in src exists in %s', (_, bundle) => {
    const available = keys(bundle as Record<string, unknown>)
    expect([...used].filter((k) => !available.has(k))).toEqual([])
  })

  it('en and ru have the same keys', () => {
    expect([...keys(en)].sort()).toEqual([...keys(ru)].sort())
  })
})
