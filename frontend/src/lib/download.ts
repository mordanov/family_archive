/** Starts a browser download of [url] (a same-origin attachment) without leaving the page. */
export function startDownload(url: string): void {
  const a = document.createElement('a')
  a.href = url
  a.rel = 'noopener'
  document.body.appendChild(a)
  a.click()
  a.remove()
}
