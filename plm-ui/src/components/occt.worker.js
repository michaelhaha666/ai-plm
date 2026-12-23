import occtimportjs from 'occt-import-js'
import wasmUrl from 'occt-import-js/dist/occt-import-js.wasm?url'

/**
 * Turns STEP, IGES and BREP files into triangles, using OpenCascade compiled to WebAssembly. It runs in a
 * worker because a large assembly takes many seconds, in which the page has to stay usable.
 *
 * The library is LGPL-2.1. It is used unmodified and as a separate file; see public/licenses.
 */
self.onmessage = async ({ data: { bytes, format } }) => {
  try {
    const response = await fetch(wasmUrl)
    if (!response.ok) throw new Error('几何内核文件没有下载成功：HTTP ' + response.status)
    const occt = await occtimportjs({ wasmBinary: await response.arrayBuffer() })
    const read = { STEP: occt.ReadStepFile, IGES: occt.ReadIgesFile, BREP: occt.ReadBrepFile }[format]
    const result = read(new Uint8Array(bytes), { linearUnit: 'millimeter', linearDeflectionType: 'bounding_box_ratio', linearDeflection: 0.001, angularDeflection: 0.5 })
    if (!result?.success) throw new Error('文件无法解析，可能已损坏或不是标准的 ' + format + ' 文件')
    const meshes = result.meshes.map((m) => ({
      color: m.color || null,
      position: new Float32Array(m.attributes.position.array),
      normal: m.attributes.normal ? new Float32Array(m.attributes.normal.array) : null,
      index: new Uint32Array(m.index.array)
    }))
    self.postMessage({ meshes }, meshes.flatMap((m) => [m.position.buffer, m.index.buffer, ...(m.normal ? [m.normal.buffer] : [])]))
  } catch (e) {
    self.postMessage({ error: e?.message || String(e) })
  }
}
