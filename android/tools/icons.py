# Convert the site's line icons (24x24 SVG snippets) into Android VectorDrawables.
import re, sys, os, math
OUT = sys.argv[1]
icons = {}
src = open('/home/claude/phonedrive/public/icons.js').read()
for m in re.finditer(r"^\s*(\w+): '(.*)',$", src, re.M): icons[m.group(1)] = m.group(2)
extra = {
  'search': '<circle cx="11" cy="11" r="6.5"/><path d="M16 16l4.5 4.5"/>',
  'more': '<path d="M12 5.5h.01M12 12h.01M12 18.5h.01"/>',
  'back': '<path d="M19 12H5M11 6l-6 6 6 6"/>',
  'file': '<path d="M6 3h8l5 5v13H6z"/><path d="M14 3v5h5"/>',
  'image': '<rect x="3.5" y="4.5" width="17" height="15" rx="2"/><circle cx="9" cy="10" r="1.8"/><path d="M4 17l5-4.5 4 3.5 3-2.5 4.5 4"/>',
  'video': '<rect x="3" y="6" width="13" height="12" rx="2"/><path d="M16 10.5l5-3v9l-5-3"/>',
  'music': '<path d="M9 18V5.5l10-2V16"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="16" r="2.5"/>',
  'doc': '<path d="M6 3h8l5 5v13H6z"/><path d="M14 3v5h5M9 13h7M9 17h5"/>',
  'archive': '<rect x="3.5" y="4" width="17" height="5" rx="1"/><path d="M5 9v10.5h14V9M10 13h4"/>',
  'link': '<path d="M10 14a4.5 4.5 0 0 0 6.4 0l3-3a4.5 4.5 0 0 0-6.4-6.4l-1 1M14 10a4.5 4.5 0 0 0-6.4 0l-3 3a4.5 4.5 0 0 0 6.4 6.4l1-1"/>',
  'edit': '<path d="M4 20h4L19 9l-4-4L4 16z"/><path d="M13.5 6.5l4 4"/>',
  'refresh': '<path d="M20 12a8 8 0 1 1-2.3-5.7M20 4v5h-5"/>',
  'restore': '<path d="M4 12a8 8 0 1 0 2.3-5.7M4 4v5h5"/>',
  'folderPlus': '<path d="M3 7.5A2.5 2.5 0 0 1 5.5 5H9l2 2h7.5A2.5 2.5 0 0 1 21 9.5v8A2.5 2.5 0 0 1 18.5 20h-13A2.5 2.5 0 0 1 3 17.5z"/><path d="M12 10.5v6M9 13.5h6"/>',
  'cloud': '<path d="M7 18.5h10.5a4 4 0 0 0 .6-8A6 6 0 0 0 6.6 9.2 4.7 4.7 0 0 0 7 18.5z"/>',
  'eye': '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/>',
  'eyeOff': '<path d="M10 5.7A9.8 9.8 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-2.6 3.4M6.6 6.7C3.9 8.4 2.5 12 2.5 12S6 18.5 12 18.5a9.3 9.3 0 0 0 5-1.4M3 3l18 18M9.9 9.9a3 3 0 0 0 4.2 4.2"/>',
  'users': '<circle cx="9" cy="8" r="3.5"/><path d="M2.5 19.5c1.2-3.3 3.6-5 6.5-5s5.3 1.7 6.5 5"/><path d="M15.5 4.8a3.5 3.5 0 0 1 0 6.4M17.5 14.7c2 .6 3.3 2.2 4 4.8"/>',
  'chart': '<path d="M4 20V10M10 20V4M16 20v-7M21 20H3"/>',
  'server': '<rect x="3.5" y="4" width="17" height="7" rx="1.5"/><rect x="3.5" y="13" width="17" height="7" rx="1.5"/><path d="M7 7.5h.01M7 16.5h.01"/>',
  'chevron': '<path d="M9 5l7 7-7 7"/>',
  'copy': '<rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V5.5A1.5 1.5 0 0 0 14.5 4h-9A1.5 1.5 0 0 0 4 5.5v9A1.5 1.5 0 0 0 5.5 16H8"/>',
  'pause': '<rect x="6.5" y="5" width="3.8" height="14" rx="1" fill="currentColor" stroke="none"/><rect x="13.7" y="5" width="3.8" height="14" rx="1" fill="currentColor" stroke="none"/>',
  'next': '<path d="M6 5.5v13l9.5-6.5z" fill="currentColor" stroke="none"/><path d="M18.5 5.5v13"/>',
  'prev': '<path d="M18 5.5v13l-9.5-6.5z" fill="currentColor" stroke="none"/><path d="M5.5 5.5v13"/>',
  'rewind': '<path d="M5 12a7 7 0 1 0 2.1-5M5 3.5V7h3.5"/>',
  'forward': '<path d="M19 12a7 7 0 1 1-2.1-5M19 3.5V7h-3.5"/>',
  'repeat': '<path d="M17 3.5l3 3-3 3M20 6.5H8a4 4 0 0 0-4 4V12M7 20.5l-3-3 3-3M4 17.5h12a4 4 0 0 0 4-4V12"/>',
  'fullscreen': '<path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/>',
  'sort': '<path d="M7 4v16M3.5 7.5L7 4l3.5 3.5M17 20V4M13.5 16.5L17 20l3.5-3.5"/>',
  'share': '<circle cx="6" cy="12" r="2.5"/><circle cx="17.5" cy="6" r="2.5"/><circle cx="17.5" cy="18" r="2.5"/><path d="M8.3 10.8l7-3.6M8.3 13.2l7 3.6"/>',
}
icons.update(extra)
def rect(a):
    x,y,w,h=[float(a.get(k,0)) for k in ('x','y','width','height')]; r=float(a.get('rx',0))
    if r==0: return f"M{x},{y}h{w}v{h}h{-w}z"
    return (f"M{x+r},{y}h{w-2*r}a{r},{r} 0 0 1 {r},{r}v{h-2*r}a{r},{r} 0 0 1 {-r},{r}"
            f"h{-(w-2*r)}a{r},{r} 0 0 1 {-r},{-r}v{-(h-2*r)}a{r},{r} 0 0 1 {r},{-r}z")
def circle(a):
    cx,cy,r=[float(a[k]) for k in ('cx','cy','r')]
    return f"M{cx-r},{cy}a{r},{r} 0 1 0 {2*r},0a{r},{r} 0 1 0 {-2*r},0z"
def attrs(s): return dict(re.findall(r'([\w-]+)="([^"]*)"', s))
os.makedirs(OUT, exist_ok=True)
for name, svg in icons.items():
    paths=[]
    for tag, body in re.findall(r'<(\w+)([^>]*)/>', svg):
        a=attrs(body)
        d = a['d'] if tag=='path' else rect(a) if tag=='rect' else circle(a)
        filled = a.get('fill')=='currentColor'
        if filled:
            paths.append(f'  <path android:pathData="{d}" android:fillColor="#FFFFFFFF"/>')
        else:
            paths.append(f'  <path android:pathData="{d}" android:strokeColor="#FFFFFFFF" android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>')
    fn = 'ic_' + re.sub(r'([A-Z])', lambda m: '_'+m.group(1).lower(), name)
    open(f'{OUT}/{fn}.xml','w').write(
      '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
      '  android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
      + '\n'.join(paths) + '\n</vector>\n')
print(len(icons), 'icons')
