"""Publish an explicitly approved APK and update only its existing Apps card.
Run on the public-site VPS after signature verification and release checks.
"""
from pathlib import Path
import argparse, hashlib, shutil, datetime, re, os
p=argparse.ArgumentParser();p.add_argument('--apk',type=Path,required=True);p.add_argument('--qr',type=Path,required=True);p.add_argument('--version',required=True);p.add_argument('--sha256',required=True);a=p.parse_args()
assert re.fullmatch(r'\d+\.\d+\.\d+',a.version)
assert re.fullmatch('[a-f0-9]{64}',a.sha256)
assert hashlib.sha256(a.apk.read_bytes()).hexdigest()==a.sha256
assert a.qr.read_bytes().startswith(b'\x89PNG\r\n\x1a\n')
root=Path('/var/www/luls-room.site'); apps=root/'apps/index.html'; text=apps.read_text()
pattern=re.compile(r'    <article id="luls-mileage".*?</article>',re.S)
assert len(pattern.findall(text))==1
backup=Path('/var/backups/luls-mileage-app-'+datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ'));backup.mkdir();shutil.copy2(apps,backup/'apps-index.html')
folder=root/'downloads/luls-mileage';folder.mkdir(exist_ok=True,parents=True)
name=f'LULS-Mileage-{a.version}-{a.sha256[:8]}.apk'
shutil.copyfile(a.apk,folder/(name+'.pending'));(folder/(name+'.pending')).chmod(0o644);(folder/(name+'.pending')).replace(folder/name)
pending=folder/'latest.pending.apk'
if pending.exists(): pending.unlink()
os.link(folder/name,pending);pending.replace(folder/'LULS-Mileage-latest.apk')
shutil.copyfile(a.qr,folder/'qr.pending.png');(folder/'qr.pending.png').chmod(0o644);(folder/'qr.pending.png').replace(folder/'download-qr.png')
(folder/'SHA256SUMS').write_text(a.sha256+'  '+name+'\n'+a.sha256+'  LULS-Mileage-latest.apk\n');(folder/'SHA256SUMS').chmod(0o644)
card=f"""    <article id="luls-mileage" class="catalog-card app-feature" aria-labelledby="mileage-title">
      <div class="feature-copy">
        <div class="app-badges"><span>Android 10+</span><span>v{a.version} · Test build</span></div>
        <h2 id="mileage-title">LULS Mileage</h2>
        <p class="feature-lead">Your drives, your dashboard, your business reports.</p>
        <p>Record drives automatically or manually, view routes on OpenStreetMap, or calculate driving mileage from leaving and destination places with a round-trip option. Guided permissions and user sign-in connect your phone to your web dashboard. Choose whether to sync existing history or enable automatic future-drive sync. Business drives appear automatically in the company dashboard when synced. Personal drives, private notes and raw GPS routes remain private.</p>
        <div class="catalog-actions">
          <a class="catalog-button" href="/downloads/luls-mileage/{name}" download="LULS-Mileage-{a.version}-debug.apk">Download Android APK ↓</a>
          <a class="catalog-button secondary" href="/mileage/">Open web dashboard →</a>
          <a class="catalog-text-link" href="https://github.com/HelloSpaghettiBot/LULS-Mileage">Full source on GitHub</a>
        </div>
        <p class="download-note">Install over your existing test version to keep saved drives. Open the app, allow permissions and sign in. Approved live-account GPS place names fill departure and destination automatically; manage this in Settings. The Map tab is in the bottom navigation. Debug-signed pilot build; real-drive and battery testing remain pending.</p>
      </div>
      <div class="app-illustration"><img src="/downloads/luls-mileage/download-qr.png?v={a.version}" alt="Scan to download the latest LULS Mileage Android APK" width="270" height="270" style="max-width:100%;height:auto"><p>Scan with your Android phone.</p></div>
    </article>"""
updated=apps.with_name('index.html.mileage-pending');updated.write_text(pattern.sub(lambda _:card,text,count=1));updated.chmod(0o644);updated.replace(apps)
print('Updated Apps APK, dashboard/source links and QR; sha256='+a.sha256)
