<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

/**
 * 三维轻量预览（E27 档 1：glTF / GLB / OBJ / STL，纯前端 WebGL）。
 *
 * ★ 为什么用 blob URL 而不是让 loader 直接请求接口地址：
 *   预览接口要带 Authorization 头，而 three 的 loader 走的是浏览器原生 fetch，
 *   拿不到我们存在 localStorage 里的 token —— 结果是一个 401 的 HTML 被当成模型解析，
 *   现象是"转圈半天然后提示格式错误"，排查方向会跑到"模型是不是坏了"上去。
 *   页面已经用带 token 的 fetch 取回字节，这里只负责渲染。
 *
 * ★ 为什么动态 import：
 *   three 及三个 loader 加起来比整个应用其余部分还大，而打开这个页面的人
 *   十个里不到一个有三维文档。静态引入会让所有人为此付首屏代价。
 *
 * ★ 三维**不烘焙水印**：几何体上没有地方贴文字，而截图/另存也拦不住。
 *   画布上那层是"提示"，不是受控手段 —— 受控仍然靠"谁能打开这份文档"（密级闸门）。
 *   这一点必须写在界面上，不能让看的人以为三维预览也受水印保护。
 */
const props = defineProps({
  url: { type: String, required: true },
  format: { type: String, default: '' },   // GLB / GLTF / OBJ / STL
  watermark: { type: String, default: '' }
})

const host = ref(null)
const err = ref('')
const loading = ref(true)
const stat = ref('')

let renderer = null
let controls = null
let frameId = 0
let observer = null

function disposeAll(THREE, scene) {
  scene?.traverse((o) => {
    if (o.geometry) o.geometry.dispose()
    const m = o.material
    if (Array.isArray(m)) m.forEach((x) => x.dispose())
    else if (m) m.dispose()
  })
  renderer?.dispose()
  renderer?.forceContextLoss?.()
  renderer = null
  controls?.dispose?.()
  controls = null
}

async function build() {
  const el = host.value
  if (!el || !props.url) return
  loading.value = true
  err.value = ''
  try {
    const THREE = await import('three')
    const { OrbitControls } = await import('three/addons/controls/OrbitControls.js')

    const width = el.clientWidth || 800
    const height = el.clientHeight || 420
    const scene = new THREE.Scene()
    scene.background = new THREE.Color(0xf4f6f8)

    const camera = new THREE.PerspectiveCamera(45, width / height, 0.1, 1e6)
    camera.position.set(3, 2, 3)

    renderer = new THREE.WebGLRenderer({ antialias: true })
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    renderer.setSize(width, height)
    el.innerHTML = ''
    el.appendChild(renderer.domElement)

    scene.add(new THREE.HemisphereLight(0xffffff, 0x606060, 1.6))
    const dir = new THREE.DirectionalLight(0xffffff, 1.4)
    dir.position.set(5, 10, 7)
    scene.add(dir)
    // 无坐标系时大装配体很容易"看起来是空的"：给一个淡淡的地面网格当参照
    scene.add(new THREE.GridHelper(10, 10, 0xdfe4ea, 0xeef1f4))

    const fmt = (props.format || '').toUpperCase()
    let object
    if (fmt === 'GLB' || fmt === 'GLTF') {
      const { GLTFLoader } = await import('three/addons/loaders/GLTFLoader.js')
      const gltf = await new GLTFLoader().loadAsync(props.url)
      object = gltf.scene
    } else if (fmt === 'OBJ') {
      const { OBJLoader } = await import('three/addons/loaders/OBJLoader.js')
      object = await new OBJLoader().loadAsync(props.url)
      object.traverse((o) => {
        // OBJ 不带材质：默认灰模，比"纯黑"更容易看出形状
        if (o.isMesh) o.material = new THREE.MeshStandardMaterial({ color: 0x9aa7b4, metalness: 0.1, roughness: 0.75 })
      })
    } else if (fmt === 'STL') {
      const { STLLoader } = await import('three/addons/loaders/STLLoader.js')
      const geo = await new STLLoader().loadAsync(props.url)
      geo.computeVertexNormals()
      object = new THREE.Mesh(geo, new THREE.MeshStandardMaterial({
        color: 0x9aa7b4, metalness: 0.1, roughness: 0.75, flatShading: false
      }))
    } else {
      throw new Error('这个格式不支持三维预览：' + (fmt || '（未知）'))
    }

    scene.add(object)

    // 自动取景：模型单位从毫米到米都有，写死相机距离的结果是"要么一个小点、要么在模型内部"
    const box = new THREE.Box3().setFromObject(object)
    if (box.isEmpty()) throw new Error('模型里没有任何几何体（空文件或导出时没勾选实体）')
    const size = box.getSize(new THREE.Vector3())
    const center = box.getCenter(new THREE.Vector3())
    object.position.sub(center)
    const radius = Math.max(size.x, size.y, size.z) || 1
    camera.position.set(radius * 1.6, radius * 1.1, radius * 1.6)
    camera.near = radius / 1000
    camera.far = radius * 100
    camera.updateProjectionMatrix()

    controls = new OrbitControls(camera, renderer.domElement)
    controls.enableDamping = true
    controls.dampingFactor = 0.08
    controls.target.set(0, 0, 0)
    controls.update()

    const tri = countTriangles(object)
    stat.value = `尺寸 ${fmtNum(size.x)} × ${fmtNum(size.y)} × ${fmtNum(size.z)}　三角面 ${tri}`
      + (tri > 200000 ? '　（面数偏高，拖动可能卡顿）' : '')

    const tick = () => {
      frameId = requestAnimationFrame(tick)
      controls?.update()
      renderer?.render(scene, camera)
    }
    tick()

    observer = new ResizeObserver(() => {
      const w = el.clientWidth || width
      const h = el.clientHeight || height
      if (!renderer) return
      camera.aspect = w / h
      camera.updateProjectionMatrix()
      renderer.setSize(w, h)
    })
    observer.observe(el)

    el.__scene = scene
  } catch (e) {
    err.value = e?.message || String(e)
  } finally {
    loading.value = false
  }
}

function countTriangles(object) {
  let n = 0
  object.traverse((o) => {
    if (!o.isMesh || !o.geometry) return
    const g = o.geometry
    n += g.index ? g.index.count / 3 : (g.attributes?.position?.count || 0) / 3
  })
  return Math.round(n)
}

function fmtNum(v) {
  if (!Number.isFinite(v)) return '-'
  return Math.abs(v) >= 100 ? v.toFixed(0) : v.toFixed(2)
}

function teardown() {
  cancelAnimationFrame(frameId)
  observer?.disconnect()
  observer = null
  const scene = host.value?.__scene
  disposeAll(null, scene)
  if (host.value) host.value.innerHTML = ''
  stat.value = ''
}

onMounted(build)
watch(() => [props.url, props.format], async () => {
  teardown()
  await build()
})
onBeforeUnmount(teardown)
</script>

<template>
  <div class="mv">
    <div ref="host" class="mv__canvas">
      <div v-if="loading" class="mv__hint">正在加载模型…</div>
      <div v-else-if="err" class="mv__err">
        <div class="mv__err-title">三维预览没打开</div>
        <div class="mv__err-body">{{ err }}</div>
      </div>
    </div>
    <!-- 画布水印：只是提示，不是受控手段（见脚本顶部说明） -->
    <div v-if="watermark" class="mv__wm" aria-hidden="true">
      <span v-for="i in 12" :key="i">{{ watermark }}</span>
    </div>
    <div v-if="stat" class="mv__stat">{{ stat }}</div>
  </div>
</template>

<style scoped>
.mv { position: relative; width: 100%; height: 100%; background: #f4f6f8; }
.mv__canvas { width: 100%; height: 100%; }
.mv__hint, .mv__err {
  position: absolute; inset: 0; display: flex; flex-direction: column;
  align-items: center; justify-content: center; gap: 6px; color: #909399; font-size: 13px;
  pointer-events: none;
}
.mv__err { color: #f56c6c; }
.mv__err-title { font-weight: 600; }
.mv__err-body { max-width: 80%; text-align: center; color: #606266; font-size: 12px; }
.mv__wm {
  position: absolute; inset: -20%; display: flex; flex-wrap: wrap; gap: 60px 90px;
  align-content: center; justify-content: center; transform: rotate(-28deg);
  pointer-events: none; overflow: hidden; opacity: 0.14; color: #303133;
  font-size: 15px; letter-spacing: 1px; user-select: none;
}
.mv__stat {
  position: absolute; left: 8px; bottom: 8px; padding: 2px 8px; border-radius: 4px;
  background: rgba(255, 255, 255, 0.82); color: #606266; font-size: 12px;
}
</style>
