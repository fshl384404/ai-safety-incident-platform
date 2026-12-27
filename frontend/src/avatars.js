export const AVATARS=[
 {key:'cobalt', label:'钴蓝', bg:'linear-gradient(140deg,#2f5eff,#1414b8)', motif:'<circle cx="20" cy="20" r="13" fill="none" stroke="#fff" stroke-width="2.4"/><circle cx="20" cy="20" r="6" fill="#fff"/>'},
 {key:'cyan', label:'亮青', bg:'linear-gradient(140deg,#00b8d9,#0057b8)', motif:'<path d="M4 25 Q12 15 20 25 T36 25" fill="none" stroke="#fff" stroke-width="2.6" stroke-linecap="round"/><path d="M4 32 Q12 22 20 32 T36 32" fill="none" stroke="#fff" stroke-width="2" opacity=".7"/>'},
 {key:'violet', label:'紫罗兰', bg:'linear-gradient(140deg,#8b5cf6,#3b1db8)', motif:'<circle cx="13" cy="14" r="3" fill="#fff"/><circle cx="27" cy="14" r="2.2" fill="#fff"/><circle cx="20" cy="24" r="3" fill="#fff"/><circle cx="12" cy="30" r="2" fill="#fff"/><circle cx="28" cy="30" r="2.6" fill="#fff"/>'},
 {key:'emerald', label:'翠绿', bg:'linear-gradient(140deg,#00c2a8,#005c6e)', motif:'<path d="M20 6 L34 20 L20 34 L6 20 Z" fill="none" stroke="#fff" stroke-width="2.4"/><path d="M20 13 L27 20 L20 27 L13 20 Z" fill="#fff"/>'},
 {key:'coral', label:'珊瑚', bg:'linear-gradient(140deg,#ff6b4a,#b81d78)', motif:'<path d="M8 30 A14 14 0 0 1 32 30" fill="none" stroke="#fff" stroke-width="3" stroke-linecap="round"/><path d="M13 30 A9 9 0 0 1 27 30" fill="none" stroke="#fff" stroke-width="2" opacity=".7"/>'},
 {key:'amber', label:'琥珀', bg:'linear-gradient(140deg,#ff9f43,#c95a0a)', motif:'<rect x="8" y="12" width="24" height="3.4" rx="1.7" fill="#fff"/><rect x="8" y="19" width="18" height="3.4" rx="1.7" fill="#fff"/><rect x="8" y="26" width="24" height="3.4" rx="1.7" fill="#fff"/>'},
 {key:'indigo', label:'靛蓝', bg:'linear-gradient(140deg,#4f7bff,#2445c4)', motif:'<path d="M20 7v26M7 20h26" stroke="#fff" stroke-width="2.6" stroke-linecap="round"/><circle cx="20" cy="20" r="5" fill="#fff"/>'},
 {key:'rose', label:'玫红', bg:'linear-gradient(140deg,#f870bf,#632bdc)', motif:'<path d="M20 20 m0 -2 a2 2 0 1 1 -0.1 0 M20 20 C20 14 28 14 28 20 C28 27 17 29 13 23 C9 17 16 9 24 11" fill="none" stroke="#fff" stroke-width="2.3" stroke-linecap="round"/>'}
]
export const AVATAR_MAP=Object.fromEntries(AVATARS.map(a=>[a.key,a]))
