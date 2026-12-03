<script setup>
/**
 * 应用根组件。
 *
 * 这里刻意只放一个 <router-view /> —— 布局（侧栏 / 顶栏）由 AppLayout 承担，
 * 登录页不走布局。若把布局写在这里，就得在根组件里判断"当前是不是登录页"，
 * 那是把路由信息泄漏进了布局层。
 */
</script>

<template>
  <router-view />
</template>
