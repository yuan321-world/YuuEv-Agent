import { createRouter, createWebHistory } from 'vue-router'
import ChatView from '@/views/ChatView.vue'
import MapExploreView from '@/views/MapExploreView.vue'
import ImagesView from '@/views/ImagesView.vue'
import ExtensionsView from '@/views/ExtensionsView.vue'
import PetDemoView from '@/views/PetDemoView.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      redirect: '/chat',
    },
    {
      path: '/chat',
      name: 'chat',
      component: ChatView,
      meta: { title: '对话' },
    },
    {
      path: '/map',
      name: 'map',
      component: MapExploreView,
      meta: { title: '地图探索' },
    },
    {
      path: '/images',
      name: 'images',
      component: ImagesView,
      meta: { title: '图片' },
    },
    {
      path: '/extensions',
      name: 'extensions',
      component: ExtensionsView,
      meta: { title: '插件与 Skill' },
    },
    {
      path: '/pet-demo',
      name: 'pet-demo',
      component: PetDemoView,
      meta: { title: 'Yuu 酱宠物调试台' },
    },
  ],
})

export default router
