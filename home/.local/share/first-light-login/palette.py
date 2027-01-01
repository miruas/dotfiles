#!/usr/bin/python3 -I
"""Generate First Light colors from the selected desktop theme."""
from pathlib import Path
import json, os, re, tempfile

RGB = re.compile(r'#[0-9a-fA-F]{6}')
FIELDS = ('primary primaryText primaryContainer secondary surface surfaceText surfaceVariant '
          'surfaceVariantText surfaceTint background backgroundText outline surfaceContainerLowest '
          'surfaceContainerLow surfaceContainer surfaceContainerHigh surfaceContainerHighest').split()
EXTRAS = ['firstLightClock','firstLightDate','firstLightFocus']
def validate(data):
    if type(data) != dict or type(data.get('light')) != bool:
        raise ValueError('Invalid palette mode')
    payload={'light': data['light']}
    for key in FIELDS + EXTRAS:
        value = data.get(key)
        if not isinstance(value,str) or not RGB.fullmatch(value):
            raise ValueError('Invalid color '+key)
        payload[key]=value
    return payload

def luminance(color):
    v=[n/255 for n in bytes.fromhex(color[1:])]
    return sum(w*(g/12.92 if g<=.04045 else ((g+.055)/1.055)**2.4) for w,g in zip((.2126,.7152,.0722),v))
def contrast(a,b):
    lo,hi=sorted((luminance(a),luminance(b)))
    return (hi+.05)/(lo+.05)

def read_preset(root,name):
    if not re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,63}',name):
        raise ValueError('Invalid theme name')
    presets=json.loads((root/'presets.json').read_text(encoding='utf-8'))
    preset=next((p for p in presets if p['id']==name),None)
    if not preset or type(preset.get('light'))!=bool:
        raise ValueError('Unknown theme')
    src=json.loads((root/(name+'.json')).read_text(encoding='utf-8'))
    light=preset['light']
    colors=src['light' if light else 'dark']
    data={k:colors[k] for k in FIELDS}
    data['light']=light
    # Keep the clock legible against a dark backdrop in both theme modes.
    # Use the matching night tint only when a daylight accent loses contrast.
    def pick(surface,candidates,minimum):
        return next((c for c in candidates if contrast(c,surface)>=minimum),
                    max(candidates,key=lambda c:contrast(c,surface)))
    data['firstLightClock']=pick('#494d52',[colors['primary'],src['dark']['primary'],src['dark']['surfaceText'],'#ffffff'],3.5)
    data['firstLightDate']=pick('#494d52',[src['dark']['surfaceText'],'#ffffff'],5)
    accent = bytes.fromhex(colors['primary'][1:])
    ink = bytes.fromhex(colors['surfaceText'][1:])
    def tint(step):
        return '#' + bytes(round((a*(20-step) + b*step)/20) for a,b in zip(accent,ink)).hex()
    data['firstLightFocus']=pick(colors['surfaceContainer'],[colors['primary']]+[tint(i) for i in range(1,21)],4.5)
    return validate(data)

def current(home):
    directory=home/'.config/theme-manager'
    selected=(directory/'selected').read_text(encoding='utf-8').strip()
    return selected,read_preset(directory,selected)

def sync(home):
    name,data=current(home)
    private=home/'.local/share/first-light-login'
    private.mkdir(exist_ok=True,mode=0o700,parents=True)
    with tempfile.NamedTemporaryFile(mode='w',encoding='ascii',dir=private,delete=False) as fp:
        json.dump(data,fp,sort_keys=True,separators=(',',':'))
        fp.write('\n')
    os.replace(fp.name,private/'palette.json')
    return name,data

if __name__=='__main__':
    try:sync(Path.home())
    except (OSError,TypeError,ValueError,KeyError,RecursionError) as exc:
        raise SystemExit('First Light color update skipped: '+str(exc))
