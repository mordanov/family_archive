// Mirror of backend pydantic schemas (kept thin/manual to avoid codegen churn).
export interface User { sub: string; grants: string[] }

export interface Tag { id: number; name: string; color: string | null }

export interface Folder {
  id: number
  parent_id: number | null
  name: string
  created_at: string
  updated_at: string
}

/** A listed sub-folder: [folder_count]/[file_count] are its direct (non-recursive) contents. */
export interface FolderWithCounts extends Folder { folder_count: number; file_count: number }
export interface FolderStats { file_count: number; total_bytes: number }

export interface FileItem {
  id: number
  uuid: string
  folder_id: number
  name: string
  size_bytes: number
  content_type: string
  has_thumbnail: boolean
  has_poster: boolean
  created_at: string
  updated_at: string
  tags: Tag[]
}

export interface Breadcrumb { id: number; name: string }
export interface FolderDetail { folder: Folder; breadcrumb: Breadcrumb[] }
export interface FolderListing { folders: FolderWithCounts[]; files: FileItem[]; next_cursor: string | null }

export interface UploadPartInfo { part_number: number; size: number; etag: string }
export interface UploadServerState {
  id: string
  folder_id: number
  filename: string
  size_bytes: number
  content_type: string
  chunk_size: number
  total_parts: number
  status: 'init' | 'uploading' | 'completed' | 'aborted'
  parts: UploadPartInfo[]
}
export interface UploadInitResponse {
  action: 'uploading' | 'skipped'
  upload?: UploadServerState
  file?: FileItem
}

export interface ZipEntry {
  path: string
  is_dir: boolean
  size: number
  compressed_size: number
  modified: string | null
}

export interface ShareOut {
  id: number
  token: string
  target_type: 'file' | 'folder'
  file_id: number | null
  folder_id: number | null
  has_password: boolean
  expires_at: string | null
  max_downloads: number | null
  download_count: number
  created_at: string
  revoked_at: string | null
}

export interface SharePublicMeta {
  token: string
  target_type: 'file' | 'folder'
  name: string
  requires_password: boolean
  expires_at: string | null
  files: FileItem[] | null
  folders: Folder[] | null
}

export interface AuditEntry {
  id: number
  user_id: number | null
  action: string
  entity_type: string | null
  entity_id: number | null
  extra_data: Record<string, unknown> | null
  ip: string | null
  created_at: string
}

export interface FileMeta {
  size_bytes?: number
  name?: string
  content_type?: string
  // image geometry
  width?: number
  height?: number
  format?: string
  // EXIF camera
  Make?: string
  Model?: string
  DateTimeOriginal?: string
  ExposureTime?: number
  FNumber?: number
  ISOSpeedRatings?: number
  FocalLength?: number
  GPSLatitude?: number
  GPSLongitude?: number
  // video
  duration?: number
  bit_rate?: number
  video_codec?: string
  audio_codec?: string
  audio_channels?: number
  audio_sample_rate?: string
  fps?: number
  [key: string]: string | number | undefined
}

export interface ApiError { code: string; message: string }

export interface DownloadItem {
  id: string
  file_id: number | null
  filename: string
  source: 'direct' | 'share'
  username: string | null
  share_id: number | null
  ip: string | null
  total_bytes: number
  bytes_sent: number
  progress_pct: number
  speed_bps: number
  status: 'active' | 'completed' | 'aborted' | 'error'
  started_at: string
  updated_at: string
  finished_at: string | null
}

export interface DownloadsOverview {
  active: DownloadItem[]
  history: DownloadItem[]
}


export type DeviceKind = 'phone' | 'tv'
export type DeviceRole = 'family' | 'guest'

export interface Device {
  id: number
  name: string
  kind: DeviceKind
  owner_username: string
  requested_at: string
  request_ip: string | null
  confirmed_at: string
  last_used_at: string | null
  role: DeviceRole
}

export interface PairingConfirmed {
  device_name: string
  device_kind: DeviceKind
  role: DeviceRole
}
