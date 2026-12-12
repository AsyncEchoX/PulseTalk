declare module 'json-bigint' {
  interface Options {
    strict?: boolean
    storeAsString?: boolean
    useNativeBigInt?: boolean
    alwaysParseAsBig?: boolean
  }

  interface JSONBigInt {
    parse(text: string): unknown
    stringify(value: unknown, replacer?: unknown, space?: string | number): string
  }

  function jsonBigint(options?: Options): JSONBigInt
  export default jsonBigint
}
