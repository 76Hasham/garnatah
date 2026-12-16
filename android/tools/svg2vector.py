# Converts the Garnatah seal SVG (paths, circles, groups, 3 gradients) into Android VectorDrawables.
import re, sys, xml.etree.ElementTree as ET
SVG = '{http://www.w3.org/2000/svg}'
GRAD = {
 'gold': '<gradient android:type="linear" android:startX="0" android:startY="0" android:endX="200" android:endY="200">'
         '<item android:offset="0" android:color="#FFFFF1C2"/><item android:offset="0.35" android:color="#FFE9B949"/>'
         '<item android:offset="0.7" android:color="#FFC8962F"/><item android:offset="1" android:color="#FF8A6420"/></gradient>',
 'rasp': '<gradient android:type="radial" android:centerX="100" android:centerY="80" android:gradientRadius="122">'
         '<item android:offset="0" android:color="#FFE0559A"/><item android:offset="0.7" android:color="#FFC9367F"/><item android:offset="1" android:color="#FF8E1F57"/></gradient>',
 'core': '<gradient android:type="radial" android:centerX="100" android:centerY="94" android:gradientRadius="76">'
         '<item android:offset="0" android:color="#FF2A0D1C"/><item android:offset="1" android:color="#FF0A0A0B"/></gradient>',
}
def color(v, opacity=1.0):
    if v is None or v == 'none': return None
    if v.startswith('#'):
        h = v[1:]
        if len(h) == 3: h = ''.join(c * 2 for c in h)
        return '#%02X%s' % (round(255 * opacity), h.upper())
    return v
def circle_d(cx, cy, r):
    return f"M{cx-r},{cy}a{r},{r} 0 1,0 {2*r},0a{r},{r} 0 1,0 {-2*r},0z"
def paint(attr, v, opacity):
    m = re.match(r'url\(#(\w+)\)', v or '')
    if m: return '', f'<aapt:attr name="android:{attr}">{GRAD[m.group(1)]}</aapt:attr>'
    c = color(v, opacity)
    return (f' android:{attr}="{c}"' if c else ''), ''
def convert(el, out, depth=1):
    ind = '  ' * depth
    for c in el:
        tag = c.tag.replace(SVG, '')
        if tag == 'defs': continue
        if tag == 'g':
            t = c.get('transform', '')
            m = re.match(r'translate\(([-\d.]+) ([-\d.]+)\) scale\(([-\d.]+)\) translate\(([-\d.]+) ([-\d.]+)\)', t)
            if m:
                a, b, s, d, e = map(float, m.groups())
                out.append(f'{ind}<group android:scaleX="{s}" android:scaleY="{s}" android:translateX="{a + s*d:.3f}" android:translateY="{b + s*e:.3f}">')
            else:
                out.append(f'{ind}<group>')
            convert(c, out, depth + 1)
            out.append(f'{ind}</group>')
            continue
        if tag == 'path': d = c.get('d')
        elif tag == 'circle': d = circle_d(float(c.get('cx')), float(c.get('cy')), float(c.get('r')))
        else: continue
        op = float(c.get('opacity', '1'))
        fa, fx = paint('fillColor', c.get('fill', '#000'), op)
        sa, sx = paint('strokeColor', c.get('stroke'), op)
        attrs = f'android:pathData="{d}"{fa}{sa}'
        if c.get('stroke') and c.get('stroke') != 'none':
            attrs += f' android:strokeWidth="{c.get("stroke-width", "1")}"'
            lj = c.get('stroke-linejoin')
            if lj: attrs += f' android:strokeLineJoin="{lj}"'
        if c.get('fill-rule') == 'evenodd': attrs += ' android:fillType="evenOdd"'
        if fx or sx: out.append(f'{ind}<path {attrs}>{fx}{sx}</path>')
        else: out.append(f'{ind}<path {attrs}/>')
def vector(svg_path, size_dp, viewport=200, wrap=None):
    root = ET.parse(svg_path).getroot()
    body = []
    if wrap:   # (scale, tx, ty) to place the seal inside a larger viewport (adaptive icon)
        s, tx, ty = wrap
        body.append(f'  <group android:scaleX="{s}" android:scaleY="{s}" android:translateX="{tx}" android:translateY="{ty}">')
        convert(root, body, 2)
        body.append('  </group>')
    else:
        convert(root, body, 1)
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'  android:width="{size_dp}dp" android:height="{size_dp}dp" android:viewportWidth="{viewport}" android:viewportHeight="{viewport}">\n'
            + '\n'.join(body) + '\n</vector>\n')
if __name__ == '__main__':
    svg, res = sys.argv[1], sys.argv[2]
    open(f'{res}/drawable/logo.xml', 'w').write(vector(svg, 64))
    # adaptive icon: 108x108 viewport, seal scaled so the rosette (r=98) fits the 66dp safe circle
    s = 0.335
    open(f'{res}/drawable/ic_launcher_foreground.xml', 'w').write(vector(svg, 108, 108, (s, round(54 - 100 * s, 3), round(54 - 100 * s, 3))))
