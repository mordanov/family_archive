import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Modal } from './Modal'
import { foldersApi } from '@/api/folders'
import { formatBytes } from '@/lib/formatters'
import { startDownload } from '@/lib/download'
import { useUI } from '@/stores/uiStore'
import { mapErrorToI18n } from '@/i18n/errors'

/** Counts the folder's files recursively, asks "Download N files - X?", then starts the ZIP download. */
export function FolderDownloadDialog() {
  const { t } = useTranslation()
  const target = useUI((s) => s.downloadFolderTarget)
  const setTarget = useUI((s) => s.setDownloadFolderTarget)
  const stats = useQuery({
    queryKey: ['folder-stats', target?.id],
    queryFn: () => foldersApi.stats(target!.id),
    enabled: target !== null,
    gcTime: 0, // sizes change; always count again
  })
  if (!target) return null

  const close = () => setTarget(null)
  const data = stats.data
  let body: React.ReactNode
  if (stats.isError) body = <p className="mb-4 text-sm text-ink">{mapErrorToI18n(t, stats.error)}</p>
  else if (!data) body = <p className="mb-4 text-sm text-ink">{t('folder.downloadCounting')}</p>
  else if (data.file_count === 0) body = <p className="mb-4 text-sm text-ink">{t('folder.downloadEmpty')}</p>
  else body = <p className="mb-4 text-sm text-ink">{t('folder.downloadConfirm', { count: data.file_count, size: formatBytes(data.total_bytes) })}</p>

  return (
    <Modal open onClose={close} title={t('folder.downloadTitle', { name: target.name })}>
      {body}
      <div className="flex justify-end gap-2">
        <button onClick={close} className="btn-ghost">{t('common.cancel')}</button>
        {data && data.file_count > 0 && (
          <button
            className="btn-primary"
            onClick={() => { startDownload(foldersApi.downloadUrl(target.id)); close() }}
          >
            {t('file.download')}
          </button>
        )}
      </div>
    </Modal>
  )
}
