// ZIP32 with stored entries keeps EPUB's first record uncompressed. No platform codecs needed.
const utf8 = new TextEncoder()
const table = Uint32Array.from({ length: 256 }, (_, n) => {
  for (let i = 0; i < 8; i++) n = (n >>> 1) ^ (n & 1 ? 0xedb88320 : 0)
  return n >>> 0
})

export function crc32(data, start = 0) {
  let crc = start ^ -1
  for (const byte of data) crc = table[(crc ^ byte) & 255] ^ (crc >>> 8)
  return (crc ^ -1) >>> 0
}

function fields(layout) {
  const bytes = new Uint8Array(layout.reduce((sum, [size]) => sum + size, 0))
  const view = new DataView(bytes.buffer)
  let offset = 0
  for (const [size, value] of layout) {
    if (size === 2) view.setUint16(offset, value, true)
    else view.setUint32(offset, value, true)
    offset += size
  }
  return bytes
}

export function checkpoint(signal) {
  if (signal?.aborted) throw signal.reason ?? new DOMException('已取消导出', 'AbortError')
}

export async function yieldToUI(signal) {
  checkpoint(signal)
  await new Promise(resolve => setTimeout(resolve, 0))
  checkpoint(signal)
}

export async function zip(entries, type = 'application/zip', signal) {
  if (!entries.length || entries.length >= 65535) throw new RangeError('请分批导出文件')
  const local = [], directory = [], names = new Set()
  let offset = 0, dirSize = 0
  for (const [name, content] of entries) {
    checkpoint(signal)
    if (!name || /[\\:\0]/.test(name) || name.split('/').some(s => !s || s === '.' || s === '..') || names.has(name)) {
      throw new Error('压缩包条目名称无效或重复')
    }
    names.add(name)
    const path = utf8.encode(name)
    const bytes = typeof content === 'string' ? utf8.encode(content) : content
    const length = bytes instanceof Blob ? bytes.size : bytes.byteLength
    if (path.length >= 65535 || offset + length + dirSize + path.length * 2 + 98 >= 0xffffffff) {
      throw new RangeError('文件超过 ZIP32 上限，请分批导出')
    }
    let crc = 0
    if (bytes instanceof Blob) {
      for (let start = 0; start < length; start += 1048576) {
        checkpoint(signal)
        crc = crc32(new Uint8Array(await bytes.slice(start, start + 1048576).arrayBuffer()), crc)
      }
    } else crc = crc32(bytes)
    const common = [[2, 20], [2, 0x800], [2, 0], [2, 0], [2, 33], [4, crc], [4, length], [4, length], [2, path.length], [2, 0]]
    const header = fields([[4, 0x04034b50], ...common])
    const index = fields([[4, 0x02014b50], [2, 20], ...common, [2, 0], [2, 0], [2, 0], [4, 0], [4, offset]])
    local.push(header, path, bytes)
    directory.push(index, path)
    offset += header.length + path.length + length
    dirSize += index.length + path.length
    if (names.size % 16 === 0 || length > 2097152) await yieldToUI(signal)
  }
  checkpoint(signal)
  const end = fields([[4, 0x06054b50], [2, 0], [2, 0], [2, names.size], [2, names.size], [4, dirSize], [4, offset], [2, 0]])
  return new Blob([...local, ...directory, end], { type })
}
