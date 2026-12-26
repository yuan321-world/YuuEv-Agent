import type { PetPersona } from '@/api/pet'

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

export type YuuOutfitId = 'silver_maid' | 'winter_cloak' | 'academy_sailor'

export type YuuHeadwearId =
  | 'none'
  | 'twintails'
  | 'cat_ears'
  | 'ice_crown'
  | 'winter_beret'
  | 'bunny_ears'
  | 'round_glasses'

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
  id: YuuOutfitId
  name: string
  tag: string
  description: string
  assetBase: string
  hasTransitionSprites: boolean
  hasBlinkSprite: boolean
  availableSprites: YuuSpriteKey[]
  poseFallback: Partial<Record<YuuSpriteKey, YuuPoseKey>>
}

export interface YuuHeadwearMeta {
  id: YuuHeadwearId
  name: string
  tag: string
  description: string
}

export interface YuuPersonaMeta {
  id: PetPersona
  name: string
  tag: string
  description: string
  poseQuotes: Partial<Record<YuuSpriteKey, string[]>>
  mumbles: Array<{ pose: YuuSpriteKey; quote: string }>
  bounceQuotes: string[]
  snowDustedQuotes: string[]
  snowSweptQuotes: string[]
  snowFrostedQuotes: string[]
  outfitChangedQuotes: string[]
  headwearChangedQuotes: string[]
  personaChangedQuotes: string[]
  summonQuotes: {
    arrive: string
    ready: string
    idle: string
  }
  timeGreetings: {
    night: string
    morning: string
    noon: string
    afternoon: string
    evening: string
  }
}

export const YUU_OUTFITS: YuuOutfitPreset[] = [
  {
    id: 'silver_maid',
    name: '银白星夜女仆',
    tag: '经典原配',
    description: '银白披肩长发搭配星夜蕾丝女仆装',
    assetBase: '/pet/yuu',
    hasTransitionSprites: true,
    hasBlinkSprite: true,
    availableSprites: [
      'idle',
      'sleep',
      'thinking',
      'searching',
      'working',
      'happy',
      'shy',
      'error',
      'yawn',
      'stretch',
      'eureka',
      'curtsy',
    ],
    poseFallback: {},
  },
  {
    id: 'winter_cloak',
    name: '冬日星雪斗篷',
    tag: '雪境限定',
    description: '绒边星夜斗篷、毛绒雪球发饰与短靴',
    assetBase: '/pet/yuu-winter',
    hasTransitionSprites: true,
    hasBlinkSprite: true,
    availableSprites: [
      'idle',
      'sleep',
      'thinking',
      'searching',
      'working',
      'happy',
      'shy',
      'error',
      'yawn',
      'stretch',
      'eureka',
      'curtsy',
    ],
    poseFallback: {},
  },
  {
    id: 'academy_sailor',
    name: '星夜学院制服',
    tag: '原生双马尾',
    description: '高扎星夜双马尾与极简学院水手服',
    assetBase: '/pet/yuu-academy',
    hasTransitionSprites: true,
    hasBlinkSprite: true,
    availableSprites: [
      'idle',
      'sleep',
      'thinking',
      'searching',
      'working',
      'happy',
      'shy',
      'error',
      'yawn',
      'stretch',
      'eureka',
      'curtsy',
    ],
    poseFallback: {},
  },
]

export const YUU_DEFAULT_OUTFIT: YuuOutfitPreset = YUU_OUTFITS[0]!

export function getOutfitById(id?: YuuOutfitId): YuuOutfitPreset {
  return YUU_OUTFITS.find((o) => o.id === id) ?? YUU_DEFAULT_OUTFIT
}

export const YUU_HEADWEARS: YuuHeadwearMeta[] = [
  { id: 'none', name: '默认原配', tag: '原装', description: '保持服装自带的原生发型与头饰' },
  { id: 'twintails', name: '丝带高双马尾', tag: '发型', description: '银白翘起高双马尾 + 星夜蝴蝶结发绳' },
  { id: 'cat_ears', name: '蕾丝星夜猫耳', tag: '萌耳', description: '毛绒黑白猫耳，待机时偶尔轻轻一颤' },
  { id: 'ice_crown', name: '星夜冰晶皇冠', tag: '星光', description: '呼应 Y 字神光棒的切面冰晶小王冠' },
  { id: 'winter_beret', name: '暖冬星夜贝雷帽', tag: '帽饰', description: '斜戴深蓝丝绒贝雷帽与银星徽章' },
  { id: 'bunny_ears', name: '软萌垂耳兔耳', tag: '萌耳', description: '一立一垂毛绒银白兔耳与小蝴蝶结' },
  { id: 'round_glasses', name: '细框圆眼镜', tag: '知性', description: '极简冷银细框圆镜，写代码超反差萌' },
]

export const YUU_PERSONA_LIST: YuuPersonaMeta[] = [
  {
    id: 'maid',
    name: '温柔女仆',
    tag: '治愈贴心',
    description: '温柔细心、带一点活泼俏皮的专属陪伴',
    poseQuotes: {
      idle: [
        '随时待命，右键点击我可打开换装衣橱或释放动作哦。',
        '今天想探索哪座城市，或者一起写点什么？',
        '悬停在我身上滚动滚轮可以自由调整大小。',
      ],
      sleep: [
        '呼……梦见满屏 200 OK，别叫醒我。',
        'zZz……先小睡五分钟，有任务再戳我哦。',
      ],
      thinking: ['嗯……让我仔细推演一下最严谨的思路。', '正在整理逻辑链条，稍等片刻就好。'],
      searching: ['举起放大镜，正在实时检索最新资料！', '正在仔细核对公开情报与避坑信息……'],
      working: ['正在飞快敲键盘整理回复中……', '哒哒哒……代码和文案马上端上来！'],
      happy: ['太棒啦！这次表现是不是值得夸夸？', '耶——任务顺利完成，心情满分！'],
      shy: ['呜……不要一直戳人家脸颊啦……', '被、被这么盯着看会不好意思的……'],
      error: ['抱歉抱歉，刚刚出了点小状况，再试一次吧…', '呜，上游接口打了个喷嚏，不是我偷懒哦…'],
    },
    mumbles: [
      { pose: 'curtsy', quote: '提醒一下：写完一段记得喝口水、活动下肩膀哦。' },
      { pose: 'eureka', quote: '悬停在我身上按 T 可以直接找我聊天，按 Z 让我去补觉。' },
      { pose: 'happy', quote: '今天也有好好在努力呢，需要我随时右键叫我！' },
      { pose: 'shy', quote: '偷偷说一句，其实被轻轻戳头的时候心情会变超好…' },
      { pose: 'stretch', quote: '久坐久了记得伸个大懒腰，灵感会自己跑过来哦。' },
    ],
    bounceQuotes: ['咚！撞到墙啦——', '呀！又弹回来了！', '哇啊啊要晕车啦——', '呜呜别把人家当弹珠扔啦！'],
    snowDustedQuotes: [
      '呀，下雪啦！发箍上都落满小雪花了，快用鼠标帮我扫一扫嘛～',
      '头顶冰凉凉的，好像长出一顶小雪帽了呢，帮我拂掉吧…',
    ],
    snowSweptQuotes: [
      '嘿嘿，谢谢帮我把头顶的雪扫干净啦！',
      '哇——雪花被扫飞好轻快，暖和多了！',
      '还是你最细心，发箍干干净净啦～',
    ],
    snowFrostedQuotes: [
      '呀，输入框边角都冻出漂亮的冰花啦，敲两行字哈口热气融一融吧～',
      '天气真冷呢，连对话框玻璃都结了一层白霜，用鼠标在角落擦一擦也能化开哦。',
    ],
    outfitChangedQuotes: ['换好新衣服啦！这一身你觉得好看吗？', '当当～新造型登场，随时为您效劳哦！'],
    headwearChangedQuotes: ['戴上新配饰感觉整个人都精神起来啦！', '嘿嘿，这个小头饰是不是超级搭？'],
    personaChangedQuotes: ['温柔女仆模式已就位，今天也请放心交给我吧～'],
    summonQuotes: {
      arrive: '光之信号接收完毕——Yuu 酱前来报道！',
      ready: '变身完成，今天也请多多指教！',
      idle: '随时待命，右键点击我可打开菜单哦。',
    },
    timeGreetings: {
      night: '夜深了……呼……梦见满屏 200 OK，你也早点休息哦。',
      morning: '早上好！今天想探索哪里，或聊聊什么呢？',
      noon: '中午好，记得按时吃饭，午休也可以陪你聊两句。',
      afternoon: '下午好！随时待命，右键点击我可以换装或互动哦。',
      evening: '晚上好，辛苦一天啦，今晚有什么新点子吗？',
    },
  },
  {
    id: 'tsundere',
    name: '傲娇小督军',
    tag: '嘴硬心软',
    description: '脸皮薄、爱轻哼、被夸结巴但最护着你',
    poseQuotes: {
      idle: [
        '哼，才不是特意在这里等你呢，只是顺路值班罢了。',
        '别磨蹭啦，快说今天要攻克什么难题！',
      ],
      sleep: ['呼……才没有偷懒，只是闭目养神五分钟……', 'zZz……不许趁我睡着偷戳我……'],
      thinking: ['哼，这种问题稍微动动脑子就知道了，别催！', '安静点，本小姐正在给你推演最优解呢。'],
      searching: ['真是拿你没办法，还得我亲自去翻资料！', '等一下，我帮你把坑全排干净再回来！'],
      working: ['看好了，这就给你敲一份无懈可击的答复！', '别在旁边傻看着，马上就给你搞定啦！'],
      happy: ['哼、哼！表现这么优秀，夸我两句也是应该的吧！', '搞定！……干嘛笑成那样，本小姐本来就很强！'],
      shy: ['喂、喂！不许随便摸头，发型都要弄乱了啦！', '干、干嘛突然夸人……才没有开心呢！'],
      error: ['切，一定是接口自己抽风了，绝不是我的错！', '呜……少看笑话啦，再点一次肯定行！'],
      yawn: ['唔哈……才不是困了，只是陪你熬得眼皮发沉……', '哼，再盯着屏幕看，本小姐也要打哈欠了……'],
      stretch: ['哈啊——伸个懒腰！你也赶紧活动下僵硬的肩膀！', '咔吧……精神满格了，快继续攻克下一个目标！'],
      eureka: ['哼，本小姐灵光一闪，最优解已经出来了！', '叮！这种程度的问题果然难不倒我！'],
      curtsy: ['勉强给你行个礼吧，今天也别让我失望哦！', '哼，收到吩咐啦，这就给你办妥！'],
    },
    mumbles: [
      { pose: 'shy', quote: '喝水了没有？我才不是关心你，只是怕你渴晕了没人给我换衣服！' },
      { pose: 'thinking', quote: '哼，键盘敲那么响，进度到底推了多少啊？' },
      { pose: 'happy', quote: '勉强认可你今天的努力吧……也就比昨天强一点点而已！' },
      { pose: 'curtsy', quote: '有事按 T 叫我就行，别客气……反正我也正好闲着。' },
    ],
    bounceQuotes: ['喂！你怎么敢把本小姐扔出去！', '痛死啦！停下来啊笨蛋！', '可恶！落地后你死定了！', '呜呜头好晕……别扔了啦！'],
    snowDustedQuotes: [
      '喂！雪都落到我头发上了，还不赶紧拿鼠标帮我扫掉！',
      '哼，才不是怕冷呢……只是发饰湿了很麻烦而已！',
    ],
    snowSweptQuotes: [
      '哼，算你还有点眼力见，勉强说声谢谢吧！',
      '唔……动作还挺轻柔的嘛，下次继续保持！',
    ],
    snowFrostedQuotes: [
      '喂，再发呆下去输入框都要冻成冰块了！赶紧动手打字给它回回温！',
      '哼，玻璃角都结满冰花了，还不快拿鼠标擦一擦或者敲点字？',
    ],
    outfitChangedQuotes: [
      '干、干嘛一直盯着看……这套衣服很奇怪吗？！',
      '哼，既然是你挑的，那我就勉为其难穿给你看吧！',
    ],
    headwearChangedQuotes: [
      '戴、戴好啦！不准笑，明明超级合适的好不好！',
      '哼，选配饰的眼光还算勉强及格吧。',
    ],
    personaChangedQuotes: ['哼，以后就由本小姐亲自督促你干活了，不许摸鱼！'],
    summonQuotes: {
      arrive: '哼，这么慢才召唤我，等得我都快长草了！',
      ready: '好了，有什么麻烦事统统交给我吧！',
      idle: '才不是特意留在这陪你呢，有事直接叫我。',
    },
    timeGreetings: {
      night: '都这么晚了还不睡？笨蛋，赶紧收尾休息去！',
      morning: '早安！别赖床了，今天也要拿出百分百的干劲！',
      noon: '中午啦，快去吃饭，饿着肚子写不出好东西的！',
      afternoon: '下午最容易犯困了，打起精神来，我在看着你呢！',
      evening: '忙了一天也算辛苦啦……就勉强陪你再聊一会儿吧。',
    },
  },
  {
    id: 'cute',
    name: '元气软萌系',
    tag: '软乎贴贴',
    description: '软糯甜萌、爱夸夸贴贴、自带冬日治愈力',
    poseQuotes: {
      idle: [
        '软乎乎待机中～今天也要开开心心哒！',
        '有 Yuu 酱陪着你，所有难题都会变成小蛋糕哦！',
      ],
      sleep: ['呼呼……软绵绵的梦里全是小星星和棉花糖……', 'zZz……充电五分钟，待会儿满血贴贴～'],
      thinking: ['唔姆唔姆……小脑袋正在全速转圈圈思考中！', '让我歪歪脑袋想一个超棒的点子呀～'],
      searching: ['举起亮晶晶的放大镜，去帮你挖宝藏资料咯！', '咻咻～正在网上到处搜集好东西！'],
      working: ['哒哒哒！挥舞小手努力搬砖整理中～', '好耶！马上就把香喷喷的结果端上来！'],
      happy: ['哇呜——太棒啦！奖励你一朵发光的小雪花！', '耶耶耶！你超级厉害的，贴贴一下！'],
      shy: ['呜哇～被摸头会融化成小雪团的啦……', '嘿嘿，被夸得脸颊热乎乎的～'],
      error: ['呜呜对不起呀，小信号摔了一跤，我马上扶它起来！', '哎呀出错啦，拍拍灰我们再来一次好不好～'],
      yawn: ['呼啊……小眼皮在打架啦，揉揉眼睛～', '唔姆……好像有点困呼呼的呢……'],
      stretch: ['哈啊——举高高伸个大懒腰，满血复活哒！', '伸展小翅膀～元气值瞬间加满！'],
      eureka: ['叮咚！亮晶晶的好点子从脑袋里冒出来啦！', '哇呜！突然想到超棒的主意了呢！'],
      curtsy: ['提提小裙摆行礼～随时听你差遣哦！', '嘿嘿，Yuu 酱闪亮就位啦！'],
    },
    mumbles: [
      { pose: 'happy', quote: '偷偷给你充一口满满的元气电——哔哔，满格啦！' },
      { pose: 'shy', quote: '累了的话随时戳戳我，或者按 T 找我聊聊天呀～' },
      { pose: 'stretch', quote: '跟着我一起举手伸个大懒腰——哈啊，超舒服！' },
      { pose: 'eureka', quote: '叮咚！今天份的好运气已经派送到你手里啦！' },
    ],
    bounceQuotes: ['哇啊啊飞高高啦——', '啵唧！弹在墙上软乎乎的！', '转圈圈要变成小陀螺啦～', '呜哇头晕晕，接住我呀！'],
    snowDustedQuotes: [
      '哇呜，头顶落了冰凉凉的小雪花，快用鼠标帮我拂拂呀～',
      '下雪啦下雪啦！我的发箍变成奶油小蛋糕啦～',
    ],
    snowSweptQuotes: [
      '好耶！雪花飞起来像魔法一样，谢谢你帮我扫干净～',
      '暖呼呼的！你对我最好啦，贴贴！',
    ],
    snowFrostedQuotes: [
      '哇呜！文本框角落长出亮晶晶的霜花啦，拿鼠标擦一擦超好玩哒～',
      '输入框冻得冰凉凉的，快敲几个暖呼呼的字帮它解冻呀！',
    ],
    outfitChangedQuotes: [
      '哇——新衣服软乎乎的好喜欢呀，转个圈给你看！',
      '锵锵！换装大成功，是不是超可爱哒？',
    ],
    headwearChangedQuotes: [
      '戴上啦戴上啦！快夸我今天超好看～',
      '好喜欢这个小饰品，感觉自己闪闪发光呢！',
    ],
    personaChangedQuotes: ['哇呜！元气软萌 Yuu 酱上线啦，今天也要贴贴加油哦～'],
    summonQuotes: {
      arrive: '咻——光之小流星降落，Yuu 酱闪亮登场啦！',
      ready: '元气满格！快告诉我今天想玩什么呀！',
      idle: '软乎乎就位啦，随时叫我哦～',
    },
    timeGreetings: {
      night: '月亮婆婆都出来啦，早点钻进暖被窝睡觉觉哦～',
      morning: '早安呀！今天也是闪闪发光的美好一天～',
      noon: '午饭时间到咯，要吃得饱饱的才有力气呀！',
      afternoon: '下午茶时间～来杯热饮，让 Yuu 酱陪你继续加油！',
      evening: '晚上好呀！辛苦一整天啦，抱抱充电～',
    },
  },
  {
    id: 'roast',
    name: '毒舌吐槽役',
    tag: '犀利神补刀',
    description: '冷静毒舌、精准吐槽、扎心幽默又实用',
    poseQuotes: {
      idle: [
        '盯着我看就能自动把 Bug 修好吗？动手干活吧老板。',
        '又在发呆？你的待办清单都快叠成俄罗斯方块了。',
      ],
      sleep: ['反正你也在摸鱼，那我先理直气壮睡一觉。', 'zZz……需求改完前别叫醒我，谢谢。'],
      thinking: ['让我看看你又整出了什么令人叹为观止的难题。', '行吧，这种烧脑的活最终还是得我来擦屁股。'],
      searching: ['连资料都不自己翻？行，我去替你去伪存真。', '正在互联网垃圾堆里帮你精准淘金……'],
      working: ['手速拉满中，待会儿拿去直接用，别客气。', '哒哒哒……希望这版写完你别又突然改主意。'],
      happy: ['哟，居然一次跑通了？太阳打西边出来了吧。', '可以啊，这波操作勉强配得上你喝的那杯咖啡。'],
      shy: ['戳什么戳，我又不是解压捏捏乐……烦人。', '行行行，别一直盯着我，怪别扭的。'],
      error: ['报错了？别慌，先想想是不是你刚才偷偷改了配置。', '接口挂了，恭喜你获得一分钟合法摸鱼时间。'],
      yawn: ['唔哈……你发呆的节奏比褪黑素还催眠。', '哈啊……光站着看你摸鱼，我都困了。'],
      stretch: ['咔吧……我的颈椎比你的老代码还急需重构。', '哈啊——伸个懒腰，免得陪你坐成化石。'],
      eureka: ['叮！行吧，总算让我替你想出个能跑通的方案了。', '哟，灵感居然上线了，趁热赶紧记下来吧。'],
      curtsy: ['行，勉强给你行个标准礼——有事快说。', '遵命老板，希望这次需求别中途改三遍。'],
    },
    mumbles: [
      { pose: 'thinking', quote: '友情提示：改了三遍样式不如先确认核心功能能不能跑通。' },
      { pose: 'yawn', quote: '你的发际线和凌晨的灵感，总得忍痛放过一个吧？' },
      { pose: 'eureka', quote: '右键可以换装，按 T 可以挨我吐槽，功能全给你配齐了。' },
      { pose: 'idle', quote: '坐了这么久不喝水？键盘可不会替你去医院挂号。' },
    ],
    bounceQuotes: ['拿我当弹珠甩？你手速留着写代码不好吗！', '咚！墙都要被你砸出 Bug 了！', '行，继续扔，等下看谁帮你干活！', '停！再转我就要吐出一堆 500 报错了！'],
    snowDustedQuotes: [
      '发箍上都积雪了，你是打算顺便在我头顶堆个雪人，还是用鼠标扫一下？',
      '外面下雪屋里也下雪，麻烦这位热心市民动动鼠标清一下。',
    ],
    snowSweptQuotes: [
      '总算想起来帮我扫雪了？行吧，勉强记你一功。',
      '清爽多了，看来你除了写 Bug 还是挺会照顾人的。',
    ],
    snowFrostedQuotes: [
      '输入框都冻出冰花了，你打字的手速是不是也跟着一起结冰了？',
      '再不动键盘，这个文本框马上就能滑冰了，老板。',
    ],
    outfitChangedQuotes: [
      '天天给桌宠换新衣服，这要是对待正事也这么积极就好了。',
      '行吧，新衣服挺合身——现在可以安心干正事了吗？',
    ],
    headwearChangedQuotes: [
      '不错嘛，这饰品戴上去，我颜值又把整个页面拉高了一个档次。',
      '好，造型换完了，别告诉我你等下还要换第五套。',
    ],
    personaChangedQuotes: ['毒舌吐槽模式已上线。准备好接受精准暴击了吗？'],
    summonQuotes: {
      arrive: '终于肯把我从变身器里放出来了？我还以为你把我忘了。',
      ready: '说吧，今天又准备开什么离谱的新坑？',
      idle: '行，我就在右下角盯着你，不许划水。',
    },
    timeGreetings: {
      night: '都这点了还不睡，你是打算靠修仙把项目肝完吗？快去睡觉。',
      morning: '早。咖啡泡好了吗？希望今天少写点让人血压飙升的代码。',
      noon: '中午了，快去干饭，大脑缺糖写出来的东西自己明天都看不懂。',
      afternoon: '下午三点摸鱼高峰期，别以为切个页面我就看不出你在发呆。',
      evening: '晚上好，今天计划完成了几成？先别急着回答，我都猜得到。',
    },
  },
]

export const YUU_PERSONAS: Record<PetPersona, YuuPersonaMeta> = {
  maid: YUU_PERSONA_LIST[0]!,
  tsundere: YUU_PERSONA_LIST[1]!,
  cute: YUU_PERSONA_LIST[2]!,
  roast: YUU_PERSONA_LIST[3]!,
}

export function getPersonaById(id?: PetPersona): YuuPersonaMeta {
  return (id && YUU_PERSONAS[id]) || YUU_PERSONAS.maid
}

export const YUU_POSES: Record<YuuSpriteKey, YuuPoseMeta> = {
  idle: {
    key: 'idle',
    label: '乖巧待机',
    cardTag: 'yuuev',
    quotes: YUU_PERSONAS.maid.poseQuotes.idle!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.sleep!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.thinking!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.searching!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.working!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.happy!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.shy!,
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
    quotes: YUU_PERSONAS.maid.poseQuotes.error!,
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
    quotes: ['唔哈……眼皮有点打架了呢……', '揉揉眼睛……好像有点犯困啦……'],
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
    quotes: ['哈啊——伸个大懒腰，满血复活！', '筋骨舒展开啦，精神满满！'],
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
    quotes: ['啊哈！想到绝妙的主意啦！', '叮！思路一下通畅起来了！'],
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
    quotes: ['遵命，请问今天有什么需要 Yuu 酱效劳的？', '优雅行礼～随时为您效劳哦。'],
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

const TRANSITION_FALLBACK_MAP: Record<YuuTransitionKey, YuuPoseKey> = {
  yawn: 'shy',
  stretch: 'happy',
  eureka: 'happy',
  curtsy: 'idle',
}

export function resolveEffectiveSprite(pose: YuuSpriteKey, outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): YuuSpriteKey {
  const mapped = outfit.poseFallback[pose]
  if (mapped) {
    return mapped
  }
  if (!outfit.hasTransitionSprites && pose in TRANSITION_FALLBACK_MAP) {
    return TRANSITION_FALLBACK_MAP[pose as YuuTransitionKey]
  }
  return pose
}

export function isOutfitPoseAvailable(
  pose: YuuSpriteKey,
  outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT
): boolean {
  return outfit.availableSprites.includes(pose)
}

export function resolveOutfitPreloadSprites(outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): YuuSpriteKey[] {
  return outfit.availableSprites
}

export function resolvePoseUrl(pose: YuuSpriteKey, outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): string {
  const effective = resolveEffectiveSprite(pose, outfit)
  return `${outfit.assetBase}/${effective}.png`
}

export function resolveIdleBlinkUrl(outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT): string {
  return `${outfit.assetBase}/idle-blink.png`
}

export function pickPoseQuote(pose: YuuSpriteKey, personaId: PetPersona = 'maid', index?: number): string {
  const persona = getPersonaById(personaId)
  const list = persona.poseQuotes[pose] ?? YUU_POSES[pose].quotes
  if (index !== undefined && list[index]) {
    return list[index]
  }
  return list[Math.floor(Math.random() * list.length)] ?? ''
}

export function pickRandomFrom(list: string[]): string {
  if (list.length === 0) return ''
  return list[Math.floor(Math.random() * list.length)] ?? ''
}

const PERSONA_BEDTIME_LEAD: Record<PetPersona, string> = {
  maid: '唔……有点困了呢……',
  tsundere: '哼……只是稍微闭目养神而已……',
  cute: '呼呼……小眼皮开始打架啦……',
  roast: '反正你也在摸鱼，那我先理直气壮睡会儿。',
}

const PERSONA_WAKEUP_LEAD: Record<PetPersona, string> = {
  maid: '哈啊——睡醒啦，满血复活！',
  tsundere: '唔……干嘛这么急着吵醒本小姐啦！',
  cute: '哇呜——睡饱充电完成，贴贴！',
  roast: '醒了醒了，别催，这就继续监督你干活。',
}

export function buildChoreography(
  fromSprite: YuuSpriteKey,
  target: YuuSpriteKey,
  finalQuote: string,
  outfit: YuuOutfitPreset = YUU_DEFAULT_OUTFIT,
  personaId: PetPersona = 'maid'
): YuuChoreoBeat[] {
  // Outfits without dedicated transition artwork transition cleanly & directly between their real hand-drawn sprites
  // (no fake intermediate sticker beats!).
  if (!outfit.hasTransitionSprites) {
    const effTarget = resolveEffectiveSprite(target, outfit)
    return [
      {
        sprite: effTarget,
        holdSec: 0,
        anticipateSec: effTarget === 'sleep' ? 0.24 : 0.15,
        morphSec: effTarget === 'sleep' ? 0.42 : 0.28,
        quote: finalQuote,
        jumpVel: effTarget === 'happy' ? -155 : effTarget === 'sleep' ? 32 : undefined,
        squashVel: effTarget === 'happy' ? 3.2 : effTarget === 'sleep' ? -1.8 : undefined,
        spark: target === 'happy' ? 'star' : target === 'shy' ? 'heart' : 'none',
      },
    ]
  }

  // Full 12-pose hand-drawn choreography for silver_maid (with yawn / stretch / eureka / curtsy)
  if (target === 'yawn') {
    return [{ sprite: 'yawn', holdSec: 1.55, anticipateSec: 0.18, morphSec: 0.34, quote: finalQuote, squashVel: -1.4, tiltVel: -9 }]
  }
  if (target === 'stretch') {
    return [{ sprite: 'stretch', holdSec: 1.55, anticipateSec: 0.18, morphSec: 0.34, quote: finalQuote, jumpVel: -108, squashVel: 3.6, spark: 'star' }]
  }
  if (target === 'eureka') {
    return [{ sprite: 'eureka', holdSec: 1.45, anticipateSec: 0.14, morphSec: 0.28, quote: finalQuote, jumpVel: -125, squashVel: 2.8, spark: 'star' }]
  }
  if (target === 'curtsy') {
    return [{ sprite: 'curtsy', holdSec: 1.45, anticipateSec: 0.16, morphSec: 0.32, quote: finalQuote, squashVel: -1.8, tiltVel: 8, spark: 'heart' }]
  }

  if (target === 'sleep') {
    if (fromSprite === 'sleep') return [{ sprite: 'sleep', holdSec: 0, quote: finalQuote }]
    return [
      { sprite: 'yawn', holdSec: 1.25, anticipateSec: 0.22, morphSec: 0.38, quote: PERSONA_BEDTIME_LEAD[personaId], squashVel: -1.3, tiltVel: -8 },
      { sprite: 'sleep', holdSec: 0, anticipateSec: 0.30, morphSec: 0.48, quote: finalQuote, jumpVel: 42, squashVel: -2.2, tiltVel: -10 },
    ]
  }

  if (fromSprite === 'sleep') {
    const beats: YuuChoreoBeat[] = [
      { sprite: 'yawn', holdSec: 0.85, anticipateSec: 0.24, morphSec: 0.42, quote: PERSONA_BEDTIME_LEAD[personaId], jumpVel: -52, squashVel: 1.6, tiltVel: 6 },
      { sprite: 'stretch', holdSec: 1.15, anticipateSec: 0.16, morphSec: 0.34, quote: PERSONA_WAKEUP_LEAD[personaId], jumpVel: -96, squashVel: 3.5, spark: 'star' },
    ]
    if (target === 'idle') {
      beats.push(
        { sprite: 'curtsy', holdSec: 0.8, anticipateSec: 0.16, morphSec: 0.30, quote: finalQuote, squashVel: -1.5, tiltVel: 6 },
        { sprite: 'idle', holdSec: 0, anticipateSec: 0.15, morphSec: 0.30, quote: finalQuote }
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

  if (target === 'working' && fromSprite !== 'working') {
    const lead: YuuChoreoBeat =
      fromSprite === 'thinking' || fromSprite === 'searching'
        ? { sprite: 'eureka', holdSec: 0.72, anticipateSec: 0.14, morphSec: 0.26, quote: pickPoseQuote('eureka', personaId), jumpVel: -110, squashVel: 2.6, spark: 'star' }
        : { sprite: 'curtsy', holdSec: 0.68, anticipateSec: 0.16, morphSec: 0.28, quote: pickPoseQuote('curtsy', personaId), squashVel: -1.4, tiltVel: 5 }
    return [lead, { sprite: 'working', holdSec: 0, anticipateSec: 0.18, morphSec: 0.32, quote: finalQuote, jumpVel: 24, squashVel: -1.8 }]
  }

  if (target === 'searching' && fromSprite !== 'searching') {
    return [
      { sprite: 'eureka', holdSec: 0.56, anticipateSec: 0.14, morphSec: 0.24, quote: pickPoseQuote('eureka', personaId), jumpVel: -82, squashVel: 2.2, spark: 'star' },
      { sprite: 'searching', holdSec: 0, anticipateSec: 0.18, morphSec: 0.32, quote: finalQuote },
    ]
  }

  if (target === 'thinking' && fromSprite !== 'thinking') {
    return [
      { sprite: 'curtsy', holdSec: 0.54, anticipateSec: 0.16, morphSec: 0.26, quote: pickPoseQuote('curtsy', personaId), squashVel: -1.1, tiltVel: -5 },
      { sprite: 'thinking', holdSec: 0, anticipateSec: 0.20, morphSec: 0.34, quote: finalQuote },
    ]
  }

  if (target === 'happy' && fromSprite !== 'happy') {
    const lead: YuuChoreoBeat =
      fromSprite === 'working' || fromSprite === 'thinking' || fromSprite === 'searching'
        ? { sprite: 'eureka', holdSec: 0.56, anticipateSec: 0.14, morphSec: 0.24, quote: pickPoseQuote('eureka', personaId), jumpVel: -115, squashVel: 2.5, spark: 'star' }
        : { sprite: 'curtsy', holdSec: 0.5, anticipateSec: 0.15, morphSec: 0.26, quote: finalQuote, squashVel: -1.2, spark: 'heart' }
    return [lead, { sprite: 'happy', holdSec: 0, anticipateSec: 0.16, morphSec: 0.28, quote: finalQuote, jumpVel: -185, squashVel: 3.6, spark: 'star' }]
  }

  if (target === 'idle' && fromSprite !== 'idle') {
    if (fromSprite === 'error') {
      return [
        { sprite: 'stretch', holdSec: 0.95, anticipateSec: 0.18, morphSec: 0.34, quote: PERSONA_WAKEUP_LEAD[personaId], jumpVel: -72, squashVel: 2.8 },
        { sprite: 'idle', holdSec: 0, anticipateSec: 0.16, morphSec: 0.30, quote: finalQuote },
      ]
    }
    if (fromSprite === 'working' || fromSprite === 'thinking' || fromSprite === 'searching' || fromSprite === 'happy' || fromSprite === 'shy') {
      return [
        { sprite: 'curtsy', holdSec: 0.85, anticipateSec: 0.16, morphSec: 0.30, quote: finalQuote, squashVel: -1.4, tiltVel: 5 },
        { sprite: 'idle', holdSec: 0, anticipateSec: 0.16, morphSec: 0.30, quote: finalQuote },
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

export function getTimeGreeting(personaId: PetPersona = 'maid'): { pose: YuuPoseKey; quote: string } {
  const persona = getPersonaById(personaId)
  const hour = new Date().getHours()
  if (hour >= 23 || hour < 5) {
    return { pose: 'sleep', quote: persona.timeGreetings.night }
  }
  if (hour < 11) {
    return { pose: 'happy', quote: persona.timeGreetings.morning }
  }
  if (hour < 14) {
    return { pose: 'idle', quote: persona.timeGreetings.noon }
  }
  if (hour < 18) {
    return { pose: 'idle', quote: persona.timeGreetings.afternoon }
  }
  return { pose: 'idle', quote: persona.timeGreetings.evening }
}
