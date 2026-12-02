import { Link } from 'react-router-dom'
import { ChevronRight } from 'lucide-react'
import type { Breadcrumb as B } from '@/types/api'
import { useTranslation } from 'react-i18next'

export function Breadcrumbs({ items }: { items: B[] }) {
  const { t } = useTranslation()
  return (
    <nav aria-label={t('common.appName')} className="flex items-center gap-1 text-sm text-ink-muted">
      {items.map((b, i) => (
        <span key={b.id} className="flex items-center gap-1">
          {i > 0 && <ChevronRight size={14} />}
          <Link
            to={`/folder/${b.id}`}
            className={`rounded-md px-1.5 py-0.5 hover:bg-surface-muted ${i === items.length - 1 ? 'text-lg font-semibold tracking-tight text-ink' : ''}`}
          >
            {i === 0 || !b.name ? t('navigation.home') : b.name}
          </Link>
        </span>
      ))}
    </nav>
  )
}

