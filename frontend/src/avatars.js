// 8 款头像预设：沿用原版浅底深字的简洁风格，去掉高饱和渐变与纹样，仅以色相区分。
// key 必须与后端 Sessions.AVATARS 白名单保持一致。
export const AVATARS = [
  {key: 'cobalt',  label: '钴蓝',   tone: 222},
  {key: 'cyan',    label: '亮青',   tone: 195},
  {key: 'violet',  label: '紫罗兰', tone: 268},
  {key: 'emerald', label: '翠绿',   tone: 158},
  {key: 'coral',   label: '珊瑚',   tone: 12},
  {key: 'amber',   label: '琥珀',   tone: 36},
  {key: 'indigo',  label: '靛蓝',   tone: 236},
  {key: 'rose',    label: '玫红',   tone: 334}
].map(a => ({...a, bg: `hsl(${a.tone} 88% 94%)`, fg: `hsl(${a.tone} 65% 38%)`}))
export const AVATAR_MAP = Object.fromEntries(AVATARS.map(a => [a.key, a]))
