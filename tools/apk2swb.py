#!/usr/bin/env python3
"""APK (or jadx output folder) -> Sketchware Pro .swb
usage: python apk2swb.py app.apk|jadx_folder out.swb   (needs openssl, jadx for APKs)"""
import os, re, sys, json, glob, shutil, zipfile, tempfile, subprocess
import xml.etree.ElementTree as ET

src, out = sys.argv[1], os.path.abspath(sys.argv[2])
tmp = tempfile.mkdtemp()
if src.endswith('.apk'):
    subprocess.run(['jadx', '--deobf', '-d', tmp + '/jadx', src])
    src = tmp + '/jadx'
R = src + '/resources'
W = tmp + '/swb'
F = W + '/data/files'
for d in (F + '/java', F + '/resource', W + '/resources/images', W + '/resources/icons'):
    os.makedirs(d, exist_ok=True)
N = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(R + '/AndroidManifest.xml').getroot()
PKG = manifest.get('package')
KEY = b'sketchwaresecure'.hex()
LIB_RES = re.compile(r'^(_|\$|abc_|mtrl_|m3_|design_|material_|notification_|common_|google|firebase|gcm_|avd_|btn_|ic_m3|ic_mtrl|test_|tooltip|project_id)')

def put(name, text):
    p = f'{W}/{name}'
    os.makedirs(os.path.dirname(p), exist_ok=True)
    subprocess.run(['openssl', 'enc', '-e', '-aes-128-cbc', '-K', KEY, '-iv', KEY, '-out', p],
                   input=text.encode(), check=True)

def js(o):
    return json.dumps(o, ensure_ascii=False, separators=(',', ':'))

# values
vals = {}
for f in glob.glob(R + '/res/values/*.xml'):
    for e in ET.parse(f).getroot():
        if e.get('name'):
            vals[(e.get('type') or e.tag, e.get('name').replace('.', '_'))] = (os.path.basename(f), e)

def val(x):
    m = re.match(r'@(\w+)/([\w.]+)$', x or '')
    k = (m[1], m[2].replace('.', '_')) if m else None
    return val(vals[k][1].text) if k in vals else (x or '')

def string(name):
    k = ('string', name)
    return (vals[k][1].text or '') if k in vals else ''

# java: app package + default package, flat like Sketchware does
base = f'{src}/sources/{PKG.replace(".", "/")}'
java, names, broken = {}, set(), []
for f in glob.glob(base + '/**/*.java', recursive=True) + glob.glob(src + '/sources/defpackage/*.java'):
    n = os.path.basename(f)
    if n[:-5] in ('R', 'BuildConfig', 'DebugActivity', 'SketchApplication', 'SketchLogger', 'SketchwareUtil', 'FileUtil'):
        continue
    s = open(f, encoding='utf-8', errors='replace').read()
    sub = ''
    if n in java:  # same short name in the default package: keep it in its own folder
        sub, n = 'defpackage/', 'defpackage/' + n
        os.makedirs(f'{F}/java/defpackage', exist_ok=True)
    elif '/defpackage/' in f:
        sub = 'defpackage/'
        os.makedirs(f'{F}/java/defpackage', exist_ok=True)
        n = sub + n
    java[n] = s
    if '??' in s or 'JADX ERROR' in s or 'Method not decompiled' in s:
        broken.append(f'{n}: not fully decompiled')
    open(f'{F}/java/{n}', 'w', encoding='utf-8').write(s)

# layouts -> editor views
TYPES = {'LinearLayout': 0, 'RelativeLayout': 0, 'FrameLayout': 0, 'HorizontalScrollView': 2, 'Button': 3,
         'TextView': 4, 'EditText': 5, 'ImageView': 6, 'WebView': 7, 'ProgressBar': 8, 'ListView': 9,
         'Spinner': 10, 'CheckBox': 11, 'ScrollView': 12, 'Switch': 13}
ALIAS = {'TextInputEditText': 'EditText', 'AppCompatEditText': 'EditText', 'AppCompatImageView': 'ImageView',
         'MaterialButton': 'Button', 'MaterialTextView': 'TextView', 'SwitchMaterial': 'Switch', 'SwitchCompat': 'Switch'}

def color(x, default):
    x = val(x)
    if not x.startswith('#'):
        return default
    h = x[1:]
    if len(h) in (3, 4):
        h = ''.join(c * 2 for c in h)
    if len(h) == 6:
        h = 'ff' + h
    v = int(h, 16)
    return v - (1 << 32) if v >= 1 << 31 else v

def num(x, default=0):
    x = val(x)
    if x in ('match_parent', 'fill_parent'):
        return -1
    if x == 'wrap_content':
        return -2
    m = re.match(r'-?[\d.]+', x)
    return int(float(m[0])) if m else default

def gravity(x):
    g = {'top': 48, 'bottom': 80, 'left': 3, 'right': 5, 'start': 3, 'end': 5, 'center': 17,
         'center_vertical': 16, 'center_horizontal': 1}
    r = 0
    for p in (x or '').split('|'):
        r |= g.get(p, 0)
    return r

def beans(layout):
    result, used = [], set()

    def walk(e, parent, ptype, index):
        a = lambda k: e.get(N + k)
        tag = e.tag.split('.')[-1]
        tag = ALIAS.get(tag, tag)
        if tag not in TYPES:
            tag = 'LinearLayout'
        i = (a('id') or '').split('/')[-1] or f'auto_{tag.lower()}{len(result)}'
        while i == 'root' or i in used:
            i += f'_{len(result)}'
        used.add(i)
        lay = {'width': num(a('layout_width'), -2), 'height': num(a('layout_height'), -2),
               'orientation': 1 if a('orientation') == 'vertical' else 0,
               'gravity': gravity(a('gravity')), 'layoutGravity': gravity(a('layout_gravity')),
               'weight': num(a('layout_weight')), 'weightSum': num(a('weightSum')),
               'backgroundColor': color(a('background'), 16777215)}
        for kind, attr in (('margin', 'layout_margin'), ('padding', 'padding')):
            for side in ('Left', 'Top', 'Right', 'Bottom'):
                lay[kind + side] = num(a(attr + side) or a(attr))
        b = {'id': i, 'preId': i, 'type': TYPES[tag], 'parent': parent, 'parentType': ptype, 'index': index,
             'layout': lay, 'enabled': 1, 'clickable': 1, 'alpha': 1.0, 'scaleX': 1.0, 'scaleY': 1.0, 'customView': '',
             'text': {'text': val(a('text')), 'hint': val(a('hint')), 'textSize': num(a('textSize'), 14),
                      'textColor': color(a('textColor'), -16777216), 'hintColor': color(a('textColorHint'), -10453621),
                      'textType': 1 if 'bold' in (a('textStyle') or '') else 0,
                      'inputType': 129 if 'Password' in (a('inputType') or '') else 1,
                      'singleLine': 1 if a('singleLine') == 'true' else 0},
             'image': {'resName': (a('src') or 'default_image').split('/')[-1], 'scaleType': 'CENTER', 'rotate': 0}}
        result.append(b)
        for n, child in enumerate(e):
            walk(child, i, b['type'], n)

    path = f'{R}/res/layout/{layout}.xml'
    if os.path.exists(path):
        root = ET.parse(path).getroot()
        if root.tag == 'LinearLayout' and root.get(N + 'orientation') == 'vertical':
            for n, child in enumerate(root):
                walk(child, 'root', 0, n)
        else:
            walk(root, 'root', 0, 0)
    return result

# activities: SomeThingActivity -> page "some_thing"
pages = {'main': beans('main')}
if 'MainActivity.java' in java:
    m = re.search(r'R\.layout\.(\w+)', java['MainActivity.java'])
    if m:
        pages['main'] = beans(m[1])
activities, launcher = [], 'main'
for a in manifest.iter('activity'):
    cls = a.get(N + 'name', '').split('.')[-1]
    if not cls.endswith('Activity') or cls + '.java' not in java or cls == 'DebugActivity':
        continue
    page = re.sub(r'(?<!^)(?=[A-Z])', '_', cls[:-8]).lower()
    activities.append(cls)
    if any(c.get(N + 'name') == 'android.intent.category.LAUNCHER' for c in a.iter('category')):
        launcher = cls
    m = re.search(r'R\.layout\.(\w+)', java[cls + '.java'])
    pages[page] = beans(m[1] if m else page)
entry = lambda n: js({'fileName': n, 'fileType': 0, 'keyboardSetting': 0, 'options': 0, 'orientation': 0, 'theme': -1})
put('data/file', '@activity\n' + ''.join(entry(p) + '\n' for p in pages) + '@customview\n')
put('data/view', ''.join(f'@{p}.xml\n' + ''.join(js(b) + '\n' for b in v) + '\n' for p, v in pages.items()))
put('data/logic', '')
if launcher != 'main':
    os.makedirs(W + '/data/Injection/androidmanifest', exist_ok=True)
    open(W + '/data/Injection/androidmanifest/activity_launcher.txt', 'w').write(launcher)

# images
images = []
for f in sorted(glob.glob(R + '/res/drawable*/*') + glob.glob(R + '/res/mipmap*/*'),
                key=lambda x: ('xxhdpi' not in x, x)):
    fn = os.path.basename(f)
    n, ext = fn.split('.', 1)
    if LIB_RES.match(n) or n in names or n.startswith('ic_launcher'):
        continue
    if ext in ('png', 'jpg', 'webp'):
        shutil.copy(f, f'{W}/resources/images/{fn}')
        images.append({'curNum': 0, 'flipHorizontal': 1, 'flipVertical': 1, 'isDuplicateCollection': False,
                       'isNew': False, 'resFullName': fn, 'resName': n, 'resType': 1, 'rotate': 0,
                       'savedPos': 0, 'totalFrames': 0})
        names.add(n)
    elif ext == 'xml' and '$' not in open(f, encoding='utf-8', errors='ignore').read():
        os.makedirs(F + '/resource/drawable', exist_ok=True)
        shutil.copy(f, f'{F}/resource/drawable/{fn}')
        names.add(n)
put('data/resource', '@images\n' + ''.join(js(i) + '\n' for i in images) + '@sounds\n@fonts\n')

# layouts and app strings/colors
os.makedirs(F + '/resource/layout', exist_ok=True)
text = ' '.join(java.values())
for f in glob.glob(R + '/res/layout/*.xml'):
    if not LIB_RES.match(os.path.basename(f)) and not os.path.basename(f).startswith('select_dialog'):
        shutil.copy(f, F + '/resource/layout/')
        text += open(f, encoding='utf-8').read()
keep = {}
for t, n in set(re.findall(r'R\.(string|color|dimen|array|integer|bool)\.(\w+)', text) +
                re.findall(r'@(string|color|dimen|array|integer|bool)/([\w.]+)', text)):
    k = (t, n.replace('.', '_'))
    if k in vals and not LIB_RES.match(n) and n != 'app_name':
        keep.setdefault(vals[k][0], []).append(vals[k][1])
for fn, elements in keep.items():
    root = ET.Element('resources')
    root.extend(elements)
    os.makedirs(F + '/resource/values', exist_ok=True)
    ET.ElementTree(root).write(f'{F}/resource/values/{fn}', encoding='utf-8', xml_declaration=True)
if os.path.isdir(R + '/assets'):
    shutil.copytree(R + '/assets', F + '/assets')

# libraries, permissions, project
def lib(kind, use, **extra):
    d = {'adUnits': [], 'appId': '', 'configurations': {}, 'data': '', 'libType': kind, 'reserved1': '',
         'reserved2': '', 'reserved3': '', 'testDevices': [], 'useYn': 'Y' if use else 'N'}
    d.update(extra)
    return js(d)

compat = bool(re.search(r'import (androidx|com\.google\.android\.material)\.', text))
firebase = 'com.google.firebase' in text
db_url = re.sub(r'^https?://|/$', '', string('firebase_database_url'))
put('data/library', '@firebaseDB\n' + lib(0, firebase, data=db_url, reserved1=string('google_app_id'),
    reserved2=string('google_api_key'), reserved3=string('google_storage_bucket')) +
    '\n@compat\n' + lib(1, compat or firebase, configurations={'material3': False, 'dynamic_colors': False, 'theme': 'DayNight'}) +
    '\n@admob\n' + lib(2, False) + '\n@googleMap\n' + lib(3, False) + '\n')
perms = [p.get(N + 'name') for p in manifest.findall('uses-permission')]
put('data/permission', js([p for p in perms if p and p.startswith('android.permission.')]))
info = manifest.find('uses-sdk')
label = val(manifest.find('application').get(N + 'label', '')) or PKG.split('.')[-1]
put('project', js({'custom_icon': False, 'isIconAdaptive': False, 'sc_id': '600', 'sc_ver_code': manifest.get(N + 'versionCode', '1'),
    'sc_ver_name': manifest.get(N + 'versionName', '1.0'), 'my_ws_name': PKG.split('.')[-1], 'my_app_name': label,
    'my_sc_pkg_name': PKG, 'my_sc_reg_dt': '20261230000000', 'sketchware_ver': 150,
    'color_accent': -9930373.0, 'color_primary': -9930373.0, 'color_primary_dark': -9930373.0,
    'color_control_highlight': -2824472.0, 'color_control_normal': -9930373.0}))

with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
    for d, _, files in os.walk(W):
        for f in files:
            z.write(os.path.join(d, f), os.path.relpath(os.path.join(d, f), W))

third = sorted({'.'.join(m.split('.')[:3]) for m in re.findall(r'^import (?:static )?([\w.]+)', '\n'.join(java.values()), re.M)
                if not m.startswith(('android.', 'androidx.', 'java', 'org.json', 'com.google.', 'defpackage', PKG))})
report = [f'java files: {len(java)}', f'pages: {", ".join(pages)}', f'images: {len(images)}',
          'activities to check in AndroidManifest: ' + ', '.join(activities),
          'libraries to add by hand: ' + (', '.join(third) or 'none'), 'problem files:'] + (broken or ['none'])
open(out + '.report.txt', 'w').write('\n'.join(report) + '\n')
print('\n'.join(report))
shutil.rmtree(tmp)
