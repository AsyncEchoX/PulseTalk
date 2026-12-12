import JSONbigFactory from 'json-bigint'

const JSONbig = JSONbigFactory({ storeAsString: true })

/**
 * 无损解析后端 JSON 字符串，自动将超过 15 位的 64 位雪花 ID 转为字符串
 */
export function parseBigIntJson<T = unknown>(raw: string): T {
  return JSONbig.parse(raw) as T
}
