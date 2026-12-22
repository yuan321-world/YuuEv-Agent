<script setup lang="ts">
</script>

<template>
  <div class="mx-auto flex h-full max-w-2xl flex-col items-center justify-center px-6 text-center">
    <div class="inline-flex h-11 w-11 items-center justify-center rounded-2xl border border-neutral-200 text-neutral-600 dark:border-neutral-700 dark:text-neutral-300">
      <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
        <polygon points="3 6 9 3 15 6 21 3 21 18 15 21 9 18 3 21" />
        <line x1="9" y1="3" x2="9" y2="18" />
        <line x1="15" y1="6" x2="15" y2="21" />
      </svg>
    </div>
    <h2 class="mt-4 text-lg font-medium text-neutral-900 dark:text-neutral-100">
      地图探索与多约束路线串联
    </h2>
    <p class="mt-2 text-sm leading-6 text-neutral-500 dark:text-neutral-400">
      将于 V2 阶段接入高德地图 JS API 2.0、Redis 缓存代理、Map Agent 主动口碑避坑收集以及 Java 确定性硬约束校验引擎。
    </p>
  </div>
</template>
