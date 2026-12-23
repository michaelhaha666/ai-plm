<script setup>
/**
 * 登录页左侧的总装图：齿轮轴组件的端面视图 + 剖视图 + 明细栏 + 标题栏。
 *
 * PLM 管的就是图纸和明细栏之间的那条线，所以用一张真的画得出来的图，而不是抽象插画。
 * 几何全部由参数算出（齿数、模数、螺栓分布圆），不是描的路径。
 * 球标与明细栏同色联动：指着明细看件，或指着件看明细。
 */
import { ref } from 'vue'

const hot = ref(0)
const CX = 262, CY = 292
const pt = (r, a) => [CX + r * Math.cos(a), CY + r * Math.sin(a)].map((v) => v.toFixed(2)).join(' ')

/** 直齿轮外轮廓：每个齿 4 个点（齿根 → 齿顶 → 齿顶 → 齿根），齿侧按节距比例收窄 */
const Z = 36, RA = 176, RF = 156
const gear = (() => {
  const step = (Math.PI * 2) / Z
  let d = ''
  for (let i = 0; i < Z; i++) {
    const a = i * step
    d += `${i ? 'L' : 'M'}${pt(RF, a)}L${pt(RA, a + step * .2)}L${pt(RA, a + step * .46)}L${pt(RF, a + step * .66)}`
  }
  return d + 'Z'
})()
const bolts = Array.from({ length: 6 }, (_, i) => {
  const a = (i * Math.PI) / 3 - Math.PI / 2
  return { x: CX + 104 * Math.cos(a), y: CY + 104 * Math.sin(a) }
})
const hex = (x, y, r) => Array.from({ length: 6 }, (_, i) => `${(x + r * Math.cos((i * Math.PI) / 3)).toFixed(1)},${(y + r * Math.sin((i * Math.PI) / 3)).toFixed(1)}`).join(' ')

const rows = [
  { n: 4, code: 'DEMO-1300', name: '六角螺栓 M12x40', q: 6 },
  { n: 3, code: 'DEMO-1220', name: '深沟球轴承 6206', q: 2 },
  { n: 2, code: 'DEMO-1210', name: '齿轮轴', q: 1 },
  { n: 1, code: 'DEMO-1120', name: '端盖', q: 2 }
]
const balloons = [
  { n: 1, x: 92, y: 92, tx: 196, ty: 196 },
  { n: 2, x: 262, y: 62, tx: 262, ty: 268 },
  { n: 3, x: 430, y: 92, tx: 300, ty: 254 },
  { n: 4, x: 92, y: 494, tx: 171.9, ty: 344 }
]
</script>

<template>
  <svg class="ld" viewBox="0 0 760 760" preserveAspectRatio="xMidYMid meet">
    <defs>
      <pattern id="ld-hatch" width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)"><path d="M0 0V7" class="ld-thin" /></pattern>
      <pattern id="ld-hatch2" width="5" height="5" patternUnits="userSpaceOnUse" patternTransform="rotate(-45)"><path d="M0 0V5" class="ld-thin" /></pattern>
    </defs>
    <rect x="20" y="20" width="720" height="720" class="ld-thin" /><rect x="34" y="34" width="692" height="692" class="ld-bold" />

    <!-- 端面视图 -->
    <path :d="gear" class="ld-bold" />
    <circle :cx="CX" :cy="CY" r="166" class="ld-center" />
    <g :class="{ hot: hot === 1 }"><circle :cx="CX" :cy="CY" r="132" class="ld-line" /><circle :cx="CX" :cy="CY" r="76" class="ld-line" /></g>
    <circle :cx="CX" :cy="CY" r="104" class="ld-center" />
    <g :class="{ hot: hot === 4 }"><g v-for="(b, i) in bolts" :key="i"><circle :cx="b.x" :cy="b.y" r="14" class="ld-line" /><polygon :points="hex(b.x, b.y, 10)" class="ld-line" /></g></g>
    <g :class="{ hot: hot === 3 }"><circle :cx="CX" :cy="CY" r="60" class="ld-line" /><circle :cx="CX" :cy="CY" r="42" class="ld-line" /></g>
    <g :class="{ hot: hot === 2 }"><circle :cx="CX" :cy="CY" r="30" class="ld-bold" /><path :d="`M${CX - 7} ${CY - 29}v-7h14v7`" class="ld-line" /></g>
    <path :d="`M${CX - 200} ${CY}H${CX + 200}M${CX} ${CY - 200}V${CY + 200}`" class="ld-center" />

    <!-- A-A 剖视：与端面视图同一水平中心线，高度逐一对应 -->
    <g transform="translate(596 292)">
      <rect x="-26" y="-176" width="52" height="116" fill="url(#ld-hatch)" class="ld-bold" /><rect x="-26" y="60" width="52" height="116" fill="url(#ld-hatch)" class="ld-bold" />
      <g :class="{ hot: hot === 1 }"><path d="M26 -132h16v72h-16zM26 60h16v72h-16zM-26 -132h-16v72h16zM-26 60h-16v72h16z" fill="url(#ld-hatch2)" class="ld-line" /></g>
      <g :class="{ hot: hot === 3 }"><path d="M-26 -60h52v30h-52zM-26 30h52v30h-52z" class="ld-line" /><circle cy="-45" r="9" class="ld-line" /><circle cy="45" r="9" class="ld-line" /></g>
      <g :class="{ hot: hot === 2 }"><path d="M-78 -24l4 -4h22v-2h104v2h22l4 4v48l-4 4h-22v2h-104v-2h-22l-4 -4z" class="ld-bold ld-fill" /></g>
      <g :class="{ hot: hot === 4 }"><path d="M42 -111h9v14h-9zM42 97h9v14h-9z" class="ld-line" /></g>
      <path d="M-98 0H98M-60 -104H66M-60 104H66" class="ld-center" />
      <!-- 尺寸 -->
      <path d="M30 -176H112M30 176H112M104 -176V176" class="ld-thin" /><path d="M104 -176l-3 10h6zM104 176l-3 -10h6z" class="ld-arrow" />
      <text transform="translate(98 0) rotate(-90)" text-anchor="middle" class="ld-dim">⌀152 h7</text>
      <path d="M-26 184V214M26 184V214M-26 208H26" class="ld-thin" /><path d="M-26 208l9 -3v6zM26 208l-9 -3v6z" class="ld-arrow" />
      <text y="228" text-anchor="middle" class="ld-dim">45</text>
      <text y="-206" text-anchor="middle" class="ld-view">A-A</text>
    </g>
    <g class="ld-view"><text :x="CX - 14" y="516" text-anchor="end">A</text></g>
    <path :d="`M${CX} 500v22M${CX} 522h12`" class="ld-bold" /><path :d="`M${CX + 20} 522l-9 -3.5v7z`" class="ld-arrow" />

    <!-- 球标 -->
    <g v-for="b in balloons" :key="b.n" class="ld-balloon" :class="{ hot: hot === b.n }" @mouseenter="hot = b.n" @mouseleave="hot = 0">
      <path :d="`M${b.x} ${b.y}L${b.tx} ${b.ty}`" class="ld-thin" /><circle :cx="b.tx" :cy="b.ty" r="2.4" class="ld-dot" />
      <circle :cx="b.x" :cy="b.y" r="15" class="ld-line ld-fill" /><text :x="b.x" :y="b.y + 4.5" text-anchor="middle">{{ b.n }}</text>
    </g>

    <!-- 明细栏 + 标题栏 -->
    <g transform="translate(306 554)" class="ld-table">
      <g v-for="(r, i) in rows" :key="r.n" :class="{ hot: hot === r.n }" :transform="`translate(0 ${i * 24})`" @mouseenter="hot = r.n" @mouseleave="hot = 0">
        <rect width="420" height="24" class="ld-cell" /><text x="17" y="16" text-anchor="middle">{{ r.n }}</text><text x="46" y="16" class="ld-code">{{ r.code }}</text><text x="150" y="16">{{ r.name }}</text><text x="398" y="16" text-anchor="middle">{{ r.q }}</text>
      </g>
      <rect y="96" width="420" height="24" class="ld-cell ld-headrow" /><text x="17" y="112" text-anchor="middle">序</text><text x="46" y="112">编码</text><text x="150" y="112">名称</text><text x="398" y="112" text-anchor="middle">数量</text>
      <path d="M34 0V120M138 0V120M376 0V120" class="ld-thin" /><path d="M0 172V0H420M0 120H420" class="ld-bold" />
      <text x="14" y="152" class="ld-name">传动组件</text><path d="M210 120V172M300 120V172" class="ld-thin" />
      <text x="222" y="140" class="ld-lab">图号</text><text x="222" y="159" class="ld-code">DEMO-1200</text><text x="312" y="140" class="ld-lab">版本</text><text x="312" y="159" class="ld-code">A.1</text>
    </g>
  </svg>
</template>

<style scoped>
.ld { width: 100%; height: 100%; display: block; padding: 24px; font-family: var(--plm-font); }
.ld * { vector-effect: non-scaling-stroke; }
.ld-bold, .ld-line, .ld-thin, .ld-center { fill: none; stroke: var(--plm-text-2); transition: stroke .15s; }
.ld-bold { stroke-width: 1.7; stroke: var(--plm-text-1); }
.ld-line { stroke-width: 1.1; }
.ld-thin { stroke-width: .7; stroke: var(--plm-text-4); }
.ld-center { stroke-width: .7; stroke: var(--plm-primary); stroke-dasharray: 14 4 3 4; }
rect.ld-bold[fill^='url'] { fill: url(#ld-hatch); }
path.ld-line[fill^='url'] { fill: url(#ld-hatch2); }
.ld-fill { fill: var(--plm-bg-page); }
.ld-arrow, .ld-dot { fill: var(--plm-text-3); }
.ld text { fill: var(--plm-text-2); font-size: 12px; }
.ld .ld-code, .ld .ld-dim { font-family: var(--plm-font-mono); font-size: 11.5px; }
.ld .ld-lab { font-size: 10.5px; fill: var(--plm-text-3); }
.ld .ld-name { font-size: 17px; font-weight: 600; fill: var(--plm-text-1); }
.ld .ld-view, .ld .ld-view text { font-size: 15px; font-weight: 600; fill: var(--plm-text-1); }
.ld-cell { fill: transparent; stroke: var(--plm-text-4); stroke-width: .7; }
.ld-balloon, .ld-table g { cursor: default; }
.hot .ld-bold, .hot .ld-line, .ld-balloon.hot .ld-thin { stroke: var(--plm-primary); stroke-width: 2.2; }
.ld-balloon.hot text, .ld-table .hot text { fill: var(--plm-primary); font-weight: 600; }
.ld-balloon.hot .ld-dot { fill: var(--plm-primary); }
.ld-table .hot .ld-cell { fill: var(--plm-primary-soft); }
</style>
