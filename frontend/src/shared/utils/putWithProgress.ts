export function putFileWithProgress(
  url: string,
  file: File,
  onProgress: (percent: number) => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('PUT', url)
    xhr.setRequestHeader('Content-Type', file.type || 'video/mp4')
    xhr.setRequestHeader('If-None-Match', '*')

    xhr.upload.addEventListener('progress', (event) => {
      if (event.lengthComputable && event.total > 0) {
        onProgress(Math.round((event.loaded / event.total) * 100))
      }
    })

    xhr.addEventListener('load', () => {
      // 412: If-None-Match found the file already stored, e.g. sent by another tab.
      if ((xhr.status >= 200 && xhr.status < 300) || xhr.status === 412) {
        resolve()
        return
      }
      reject(new Error(`S3 upload failed with status ${xhr.status}`))
    })

    xhr.addEventListener('error', () => {
      reject(new Error('Network error during S3 upload'))
    })

    xhr.send(file)
  })
}
