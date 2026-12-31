function hexToBase64(hex: string): string {
  return btoa(hex.replace(/../g, (byte) => String.fromCharCode(parseInt(byte, 16))))
}

export function putFileWithProgress(
  url: string,
  file: File,
  sha256Hex: string,
  onProgress: (percent: number) => void,
): Promise<void> {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('PUT', url)
    xhr.setRequestHeader('Content-Type', file.type || 'video/mp4')
    xhr.setRequestHeader('If-None-Match', '*')
    // Signed into the URL; storage rejects the file if its bytes do not have this hash.
    xhr.setRequestHeader('x-amz-checksum-sha256', hexToBase64(sha256Hex))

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
      if (xhr.status === 400 && xhr.responseText.includes('BadDigest')) {
        reject(new Error('The uploaded data did not match the file. If the file changed, remove it and add it again.'))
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
