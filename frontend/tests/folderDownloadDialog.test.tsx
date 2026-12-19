import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '@/i18n/config'
import { FolderDownloadDialog } from '@/components/dialogs/FolderDownloadDialog'
import { foldersApi } from '@/api/folders'
import { useUI } from '@/stores/uiStore'

const download = vi.hoisted(() => vi.fn())
vi.mock('@/lib/download', () => ({ startDownload: download }))

function open() {
  useUI.getState().setDownloadFolderTarget({ id: 5, name: 'Kids' })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <FolderDownloadDialog />
    </QueryClientProvider>,
  )
}

describe('FolderDownloadDialog', () => {
  beforeEach(async () => { await i18n.changeLanguage('en') })
  afterEach(() => { vi.restoreAllMocks(); download.mockReset(); useUI.getState().setDownloadFolderTarget(null) })

  it('asks with the file count and size, and downloads the zip on confirm', async () => {
    vi.spyOn(foldersApi, 'stats').mockResolvedValue({ file_count: 12, total_bytes: 5 * 1024 * 1024 })
    open()

    expect(await screen.findByText('Download 12 files — 5.0 MB?')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Download' }))

    expect(download).toHaveBeenCalledWith(foldersApi.downloadUrl(5))
    expect(useUI.getState().downloadFolderTarget).toBeNull()
  })

  it('says there is nothing to download for a folder without files', async () => {
    vi.spyOn(foldersApi, 'stats').mockResolvedValue({ file_count: 0, total_bytes: 0 })
    open()

    expect(await screen.findByText('This folder has no files to download.')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Download' })).toBeNull()
  })

  it('cancel starts no download', async () => {
    vi.spyOn(foldersApi, 'stats').mockResolvedValue({ file_count: 1, total_bytes: 10 })
    open()
    await screen.findByText('Download 1 file — 10 B?')

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))

    await waitFor(() => expect(useUI.getState().downloadFolderTarget).toBeNull())
    expect(download).not.toHaveBeenCalled()
  })
})
