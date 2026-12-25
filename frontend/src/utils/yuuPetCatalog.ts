export type YuuPoseKey =
  | 'idle'
  | 'sleep'
  | 'thinking'
  | 'searching'
  | 'working'
  | 'happy'
  | 'shy'
  | 'error'

export type YuuTransitionKey = 'yawn' | 'stretch' | 'eureka' | 'curtsy'

export type YuuSpriteKey = YuuPoseKey | YuuTransitionKey

export type YuuBubbleMode = 'card' | 'text' | 'off'

export type YuuAiState = 'idle' | 'thinking' | 'searching' | 'streaming' | 'error'

export interface YuuPoseMeta {
  key: YuuSpriteKey
  label: string
  cardTag: string
  quotes: string[]
  breatheFreq: number
  breatheAmp: number
  swayAmp: number
  bobAmp: number
  showCardByDefault: boolean
  isTransition?: boolean
}

export interface YuuChoreoBeat {
  sprite: YuuSpriteKey
  holdSec: number
  anticipateSec?: number
  morphSec?: number
  quote?: string
  spark?: 'star' | 'heart' | 'none'
  jumpVel?: number
  squashVel?: number
  tiltVel?: number
}

export interface YuuOutfitPreset {
  id: string
  name: string
  assetBase: string
}

export const YUU_DEFAULT_OUTFIT: YuuOutfitPreset = {
  id: 'silver_maid',
  name: '银白星夜女仆',
  assetBase: '/pet/yuu',
}

export const YUU_POSES: Record<YuuSpriteKey, YuuPoseMeta> = {
  idle: {
    key: 'idle',
    label: '乖巧待机',
    cardTag: 'yuuev',
    quotes: [
      '随时待命，右键点击我可释放专属动作哦。',
      '今天想探索哪座城市，或者一起写点什么？',
      '悬停在我身上滚动滚轮可以自由调整大小。',
    ],
    breatheFreq: 2.1,
    breatheAmp: 0.024,
    swayAmp: 1.2,
    bobAmp: 1.5,
    showCardByDefault: false,
  },
  sleep: {
    key: 'sleep',
    label: '摸鱼趴睡',
    cardTag: 'yuusleep',
    quotes: [
      '呼……梦见满屏 200 OK，别叫醒我。',
      'zZz……先小睡五分钟，有任务再戳我哦。',
      '软乎乎的午休时间，梦见在逛南京梧桐大道……',
    ],
    breatheFreq: 1.25,
    breatheAmp: 0.03,
    swayAmp: 0.4,
    bobAmp: 0.6,
    showCardByDefault: true,
  },
  thinking: {
    key: 'thinking',
    label: '深度思考',
    cardTag: 'thinking',
    quotes: [
      '嗯……让我仔细推演一下最严谨的思路。',
      '正在整理逻辑链条，稍等片刻就好。',
      '这个问题很有意思，让我再多核对一步。',
    ],
    breatheFreq: 2.5,
    breatheAmp: 0.026,
    swayAmp: 2.2,
    bobAmp: 2.0,
    showCardByDefault: true,
  },
  searching: {
    key: 'searching',
    label: '联网搜寻',
    cardTag: 'searching',
    quotes: [
      '举起放大镜，正在实时检索最新资料！',
      '让我仔细翻翻多源公开资料，不放过任何细节。',
      '正在核对实时信息与避坑情报……',
    ],
    breatheFreq: 3.1,
    breatheAmp: 0.028,
    swayAmp: 2.8,
    bobAmp: 2.5,
    showCardByDefault: true,
  },
  working: {
    key: 'working',
    label: '认真干活',
    cardTag: 'working',
    quotes: [
      '正在飞快敲键盘整理回复中……',
      '哒哒哒……代码和文案马上端上来！',
      '全速运转中，争取一次输出到位。',
    ],
    breatheFreq: 5.4,
    breatheAmp: 0.032,
    swayAmp: 1.6,
    bobAmp: 3.4,
    showCardByDefault: true,
  },
  happy: {
    key: 'happy',
    label: '开心比耶',
    cardTag: 'happy!',
    quotes: [
      '太棒啦！这次表现是不是值得夸夸？',
      '耶——任务顺利完成，心情满分！',
      '被摸头了，灵感值和干劲瞬间拉满！',
    ],
    breatheFreq: 4.2,
    breatheAmp: 0.036,
    swayAmp: 2.5,
    bobAmp: 4.8,
    showCardByDefault: true,
  },
  shy: {
    key: 'shy',
    label: '害羞脸红',
    cardTag: 'shy...',
    quotes: [
      '呜……不要一直戳人家脸颊啦……',
      '被、被这么盯着看会不好意思的……',
      '干嘛突然摸头呀，虽然也不讨厌就是了。',
    ],
    breatheFreq: 3.4,
    breatheAmp: 0.026,
    swayAmp: 2.4,
    bobAmp: 1.4,
    showCardByDefault: true,
  },
  error: {
    key: 'error',
    label: '委屈道歉',
    cardTag: 'oops...',
    quotes: [
      '抱歉抱歉，刚刚出了点小状况，再试一次吧…',
      '呜，上游接口打了个喷嚏，不是我偷懒哦…',
      '好像没连上，我马上去检查一下！',
    ],
    breatheFreq: 2.0,
    breatheAmp: 0.022,
    swayAmp: 1.5,
    bobAmp: 0.8,
    showCardByDefault: true,
  },
  yawn: {
    key: 'yawn',
    label: '揉眼打哈欠',
    cardTag: 'yawn...',
    quotes: [
      '唔哈……眼皮有点打架了呢……',
      '揉揉眼睛……好像有点犯困啦……',
    ],
    breatheFreq: 1.5,
    breatheAmp: 0.032,
    swayAmp: 1.0,
    bobAmp: 0.8,
    showCardByDefault: true,
    isTransition: true,
  },
  stretch: {
    key: 'stretch',
    label: '伸大懒腰',
    cardTag: 'stretch~',
    quotes: [
      '哈啊——伸个大懒腰，满血复活！',
      '筋骨舒展开啦，精神满满！',
    ],
    breatheFreq: 2.6,
    breatheAmp: 0.038,
    swayAmp: 1.8,
    bobAmp: 2.4,
    showCardByDefault: true,
    isTransition: true,
  },
  eureka: {
    key: 'eureka',
    label: '灵光一闪',
    cardTag: 'aha!',
    quotes: [
      '啊哈！想到绝妙的主意啦！',
      '叮！思路一下通畅起来了！',
    ],
    breatheFreq: 3.8,
    breatheAmp: 0.03,
    swayAmp: 2.0,
    bobAmp: 3.2,
    showCardByDefault: true,
    isTransition: true,
  },
  curtsy: {
    key: 'curtsy',
    label: '提裙行礼',
    cardTag: 'welcome',
    quotes: [
      '遵命，请问今天有什么需要 Yuu 酱效劳的？',
      '优雅行礼～随时为您效劳哦。',
    ],
    breatheFreq: 2.2,
    breatheAmp: 0.025,
    swayAmp: 1.4,
    bobAmp: 1.4,
    showCardByDefault: true,
    isTransition: true,
  },
}

export const YUU_ACTION_ORDER: YuuPoseKey[] = [
  'idle',
  'sleep',
  'thinking',
  'searching',
  'working',
  'happy',
  'shy',
  'error',
]

export const YUU_TRANSITION_ORDER: YuuTransitionKey[] = [
  'yawn',
  'stretch',
  'eureka',
  'curtsy',
]

export const YUU_ALL_SPRITES: YuuSpriteKey[] = [
  ...YUU_ACTION_ORDER,
  ...YUU_TRANSITION_ORDER,
]

export function resolvePoseUrl(pose: YuuSpriteKey, outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): string {
  return `${outfit.assetBase}/${pose}.png`
}

export function resolveIdleBlinkUrl(outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): string {
  return `${outfit.assetBase}/idle-blink.png`
}

export function pickPoseQuote(pose: YuuSpriteKey, index?: number): string {
  const list = YUU_POSES[pose].quotes
  if (index !== undefined && list[index]) {
    return list[index]
  }
  return list[Math.floor(Math.random() * list.length)] ?? ''
}

/**
 * Builds a natural, multi-stage human choreography sequence between `fromSprite` and `target`.
 * Eliminates abrupt instant pose swaps by adding organic anticipation, transitions & follow-through.
 */
export function buildChoreography(
  fromSprite: YuuSpriteKey,
  target: YuuSpriteKey,
  finalQuote: string
): YuuChoreoBeat[] {
  // Direct playback of a standalone transition gesture
  if (target === 'yawn') {
    return [
      { sprite: 'yawn', holdSec: 1.45, anticipateSec: 0.18, morphSec: 0.34, quote: finalQuote, squashVel: -1.1, tiltVel: -7 },
    ]
  }
  if (target === 'stretch') {
    return [
      { sprite: 'stretch', holdSec: 1.35, anticipateSec: 0.18, morphSec: 0.34, quote: finalQuote, jumpVel: -82, squashVel: 3.1, spark: 'star' },
    ]
  }
  if (target === 'eureka') {
    return [
      { sprite: 'eureka', holdSec: 1.2, anticipateSec: 0.14, morphSec: 0.28, quote: finalQuote, jumpVel: -115, squashVel: 2.6, spark: 'star' },
    ]
  }
  if (target === 'curtsy') {
    return [
      { sprite: 'curtsy', holdSec: 1.25, anticipateSec: 0.16, morphSec: 0.32, quote: finalQuote, squashVel: -1.5, tiltVel: 5, spark: 'heart' },
    ]
  }

  // 1. Falling asleep: Rub eyes & yawn -> slowly curl down to sleep
  if (target === 'sleep') {
    if (fromSprite === 'sleep') {
      return [{ sprite: 'sleep', holdSec: 0, quote: finalQuote }]
    }
    return [
      {
        sprite: 'yawn',
        holdSec: 1.35,
        anticipateSec: 0.22,
        morphSec: 0.38,
        quote: '唔哈……眼皮有点打架了呢……',
        squashVel: -1.2,
        tiltVel: -8,
      },
      {
        sprite: 'sleep',
        holdSec: 0,
        anticipateSec: 0.30,
        morphSec: 0.48,
        quote: finalQuote,
        jumpVel: 42,
        squashVel: -2.2,
        tiltVel: -10,
      },
    ]
  }

  // 2. Waking up from sleep: Drowsy eye rub (yawn) -> big morning stretch -> polite settle into target
  if (fromSprite === 'sleep') {
    const beats: YuuChoreoBeat[] = [
      {
        sprite: 'yawn',
        holdSec: 0.85,
        anticipateSec: 0.24,
        morphSec: 0.42,
        quote: '唔嗯……刚睡醒，揉揉眼睛……',
        jumpVel: -52,
        squashVel: 1.6,
        tiltVel: 6,
      },
      {
        sprite: 'stretch',
        holdSec: 1.15,
        anticipateSec: 0.16,
        morphSec: 0.34,
        quote: '哈啊——伸个大懒腰，满血复活！',
        jumpVel: -92,
        squashVel: 3.4,
        spark: 'star',
      },
    ]
    if (target === 'idle') {
      beats.push(
        {
          sprite: 'curtsy',
          holdSec: 0.8,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: '久等啦，Yuu 酱重新就位！',
          squashVel: -1.4,
          tiltVel: 5,
        },
        {
          sprite: 'idle',
          holdSec: 0,
          anticipateSec: 0.15,
          morphSec: 0.30,
          quote: finalQuote,
        }
      )
    } else {
      beats.push({
        sprite: target,
        holdSec: 0,
        anticipateSec: 0.16,
        morphSec: 0.32,
        quote: finalQuote,
        spark: target === 'happy' ? 'star' : target === 'shy' ? 'heart' : 'none',
      })
    }
    return beats
  }

  // 3. Starting work: Eureka (if coming from thinking/searching) OR polite curtsy (if from idle) -> working
  if (target === 'working' && fromSprite !== 'working') {
    const lead: YuuChoreoBeat =
      fromSprite === 'thinking' || fromSprite === 'searching'
        ? {
            sprite: 'eureka',
            holdSec: 0.9,
            anticipateSec: 0.14,
            morphSec: 0.28,
            quote: '啊哈！理清思路啦，马上整理出来！',
            jumpVel: -110,
            squashVel: 2.6,
            spark: 'star',
          }
        : {
            sprite: 'curtsy',
            holdSec: 0.82,
            anticipateSec: 0.16,
            morphSec: 0.30,
            quote: '收到指令，这就为您处理！',
            squashVel: -1.4,
            tiltVel: 5,
          }
    return [
      lead,
      {
        sprite: 'working',
        holdSec: 0,
        anticipateSec: 0.18,
        morphSec: 0.32,
        quote: finalQuote,
        jumpVel: 24,
        squashVel: -1.8,
      },
    ]
  }

  // 4. Starting search: Eureka perk-up -> searching
  if (target === 'searching' && fromSprite !== 'searching') {
    return [
      {
        sprite: 'eureka',
        holdSec: 0.72,
        anticipateSec: 0.14,
        morphSec: 0.26,
        quote: '我去帮您查查最新资料！',
        jumpVel: -82,
        squashVel: 2.2,
        spark: 'star',
      },
      {
        sprite: 'searching',
        holdSec: 0,
        anticipateSec: 0.18,
        morphSec: 0.32,
        quote: finalQuote,
      },
    ]
  }

  // 5. Starting thinking: Subtle curtsy acknowledgement -> thinking
  if (target === 'thinking' && fromSprite !== 'thinking') {
    return [
      {
        sprite: 'curtsy',
        holdSec: 0.65,
        anticipateSec: 0.16,
        morphSec: 0.28,
        quote: '让 Yuu 酱仔细想想哦……',
        squashVel: -1.1,
        tiltVel: -5,
      },
      {
        sprite: 'thinking',
        holdSec: 0,
        anticipateSec: 0.20,
        morphSec: 0.34,
        quote: finalQuote,
      },
    ]
  }

  // 6. Happy cheer: Eureka (after work/think) or curtsy (from idle) -> bouncy happy!
  if (target === 'happy' && fromSprite !== 'happy') {
    const lead: YuuChoreoBeat =
      fromSprite === 'working' || fromSprite === 'thinking' || fromSprite === 'searching'
        ? {
            sprite: 'eureka',
            holdSec: 0.78,
            anticipateSec: 0.14,
            morphSec: 0.26,
            quote: '顺利搞定啦——！',
            jumpVel: -115,
            squashVel: 2.5,
            spark: 'star',
          }
        : {
            sprite: 'curtsy',
            holdSec: 0.7,
            anticipateSec: 0.15,
            morphSec: 0.28,
            quote: '嘿嘿，谢谢夸奖～',
            squashVel: -1.2,
            spark: 'heart',
          }
    return [
      lead,
      {
        sprite: 'happy',
        holdSec: 0,
        anticipateSec: 0.16,
        morphSec: 0.28,
        quote: finalQuote,
        jumpVel: -185,
        squashVel: 3.6,
        spark: 'star',
      },
    ]
  }

  // 7. Returning to idle from active states: stretch after error, or graceful maid curtsy after work/happy/shy
  if (target === 'idle' && fromSprite !== 'idle') {
    if (fromSprite === 'error') {
      return [
        {
          sprite: 'stretch',
          holdSec: 0.95,
          anticipateSec: 0.18,
          morphSec: 0.34,
          quote: '呼——伸个懒腰，重新打起精神来！',
          jumpVel: -72,
          squashVel: 2.8,
        },
        {
          sprite: 'idle',
          holdSec: 0,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: finalQuote,
        },
      ]
    }
    if (fromSprite === 'working' || fromSprite === 'thinking' || fromSprite === 'searching' || fromSprite === 'happy' || fromSprite === 'shy') {
      const wrapQuote =
        fromSprite === 'shy'
          ? '咳咳，恢复端庄女仆姿态……'
          : '任务完成，随时再吩咐我哦～'
      return [
        {
          sprite: 'curtsy',
          holdSec: 0.85,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: wrapQuote,
          squashVel: -1.4,
          tiltVel: 5,
        },
        {
          sprite: 'idle',
          holdSec: 0,
          anticipateSec: 0.16,
          morphSec: 0.30,
          quote: finalQuote,
        },
      ]
    }
  }

  return [
    {
      sprite: target,
      holdSec: 0,
      quote: finalQuote,
      spark: target === 'shy' ? 'heart' : target === 'happy' ? 'star' : 'none',
    },
  ]
}

export function getTimeGreeting(): { pose: YuuPoseKey; quote: string } {
  const hour = new Date().getHours()
  if (hour >= 23 || hour < 5) {
    return { pose: 'sleep', quote: '夜深了……呼……梦见满屏 200 OK，你也早点休息哦。' }
  }
  if (hour < 11) {
    return { pose: 'happy', quote: '早上好！今天想探索哪里，或聊聊什么呢？' }
  }
  if (hour < 14) {
    return { pose: 'idle', quote: '中午好，记得按时吃饭，午休也可以陪你聊两句。' }
  }
  if (hour < 18) {
    return { pose: 'idle', quote: '下午好！随时待命，右键点击我可以释放专属动作哦。' }
  }
  return { pose: 'idle', quote: '晚上好，辛苦一天啦，今晚有什么新点子吗？' }
}
