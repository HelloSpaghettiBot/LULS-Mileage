"""Publish an explicitly approved APK and update only its existing Apps card.
Run on the public-site VPS after signature verification and release checks.
"""
from pathlib import Path
import argparse, hashlib, shutil, re, os
p=argparse.ArgumentParser();p.add_argument('--apk',type=Path,required=True);p.add_argument('--qr',type=Path);p.add_argument('--version',required=True);p.add_argument('--sha256',required=True);a=p.parse_args()
assert re.fullmatch(r'\d+\.\d+\.\d+',a.version)
assert re.fullmatch('[a-f0-9]{64}',a.sha256)
assert hashlib.sha256(a.apk.read_bytes()).hexdigest()==a.sha256
if a.qr: assert a.qr.read_bytes().startswith(b'\x89PNG\r\n\x1a\n')
root=Path('/var/www/luls-room.site'); apps=root/'apps/index.html'; text=apps.read_text()
pattern=re.compile(r'<article\b[^>]*\bid="luls-mileage"[^>]*>.*?</article>',re.S)
assert len(pattern.findall(text))==1
folder=root/'downloads/luls-mileage';folder.mkdir(exist_ok=True,parents=True)
name=f'LULS-Mileage-{a.version}-{a.sha256[:8]}.apk'
shutil.copyfile(a.apk,folder/(name+'.pending'));(folder/(name+'.pending')).chmod(0o644);(folder/(name+'.pending')).replace(folder/name)
pending=folder/'latest.pending.apk'
if pending.exists(): pending.unlink()
os.link(folder/name,pending);pending.replace(folder/'LULS-Mileage-latest.apk')
if a.qr:
    shutil.copyfile(a.qr,folder/'qr.pending.png');(folder/'qr.pending.png').chmod(0o644);(folder/'qr.pending.png').replace(folder/'download-qr.png')
(folder/'SHA256SUMS').write_text(a.sha256+'  '+name+'\n'+a.sha256+'  LULS-Mileage-latest.apk\n');(folder/'SHA256SUMS').chmod(0o644)
original=pattern.search(text).group(0)
media=re.search(r'<a\b[^>]*class="[^"]*\blisting-media\b.*?</a>',original,re.S)
media=media.group(0) if media else '<img src="/room-assets/screenshots/luls-mileage.webp" alt="LULS Mileage local logbook" loading="lazy">'
media=media.replace('luls-mileage.webp','luls-mileage-0.2.0.png').replace('Captured from the actual released interface; no account or automation used.','Local browser logbook; no login required.').replace('Released interface','Local browser logbook')
card=f"""<article id="luls-mileage" class="catalog-card app-feature listing-card" aria-labelledby="mileage-title" data-listing-index="1">{media}<div class="feature-copy listing-copy">
<div class="listing-kicker"><span>Android 10+ · Browser</span><span class="listing-status">v{a.version}</span></div><h2 id="mileage-title">LULS Mileage</h2>
<p class="listing-summary">Track miles locally. Export clear PDF reimbursement reports. No login.</p>
<div class="catalog-actions listing-actions"><a class="catalog-button" href="/downloads/luls-mileage/{name}" download="LULS-Mileage-{a.version}-debug.apk">Download Android APK ↓</a><a class="catalog-button secondary" href="/mileage/">Open browser logbook →</a><a class="catalog-button secondary" href="https://github.com/HelloSpaghettiBot/LULS-Mileage">Source on GitHub</a><a class="catalog-button secondary" href="https://lulssquad.itch.io/luls-mileage">View on itch.io ↗</a></div>
<p class="download-note listing-status">No account or backend · Records stay on your device</p>
<details class="listing-details"><summary>Features, setup &amp; build notes</summary><p>Record drives automatically on Android, add or edit trips, classify business and personal mileage, and view OpenStreetMap. Search addresses and calculate one-way or round-trip driving miles. Set your employer rate and enter parking or tolls, then export a PDF with each business drive, mileage, rate, expenses and totals.</p><p>Install over your existing test APK to retain local drives. No login or company dashboard. Each device keeps its own library; share PDF reports yourself. Map tiles, address lookup and road calculations need internet. Local recording, manual entry and PDF exports work offline. Automatic Android GPS endpoint names can be disabled in Settings.</p><p class="download-note">Debug-signed build. Physical-drive accuracy and battery verification remain pending. No automatic cloud sync.</p><div class="listing-install-code"><img src="/downloads/luls-mileage/download-qr.png?v={a.version}" alt="Scan to download LULS Mileage" width="270" height="270"><p>Scan with your Android phone.</p></div></details></div></article>"""
updated=apps.with_name('index.html.mileage-pending');updated.write_text(pattern.sub(lambda _:card,text,count=1));updated.chmod(0o644);updated.replace(apps)
print('Updated Apps APK, dashboard/source links and QR; sha256='+a.sha256)
