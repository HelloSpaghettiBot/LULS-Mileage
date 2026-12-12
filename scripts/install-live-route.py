"""Install one reviewed Mileage-only include, backing up and validating nginx."""
from pathlib import Path
import datetime, shutil, subprocess, sys
kind=sys.argv[1]; incoming=Path(sys.argv[2])
if kind=='backend':
    config=Path('/etc/nginx/sites-available/403world.com'); marker='root /var/www/403world.com;'
elif kind=='public':
    config=Path('/etc/nginx/sites-available/luls.lol'); marker='    root /var/www/luls-room.site;'
else: raise SystemExit('Expected backend or public')
text=config.read_text(); assert text.count(marker)==1
snippet=Path('/etc/nginx/snippets/luls-mileage-'+kind+'.conf')
include='include '+str(snippet)+';'
backup=Path('/var/backups/luls-mileage-route-'+kind+'-'+datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ'))
backup.mkdir(); shutil.copy2(config,backup/config.name)
if snippet.exists(): shutil.copy2(snippet,backup/snippet.name)
snippet.write_text(incoming.read_text()); snippet.chmod(0o644)
if include not in text: config.write_text(text.replace(marker,marker+'\n'+include,1))
check=subprocess.run(['nginx','-t'],capture_output=True,text=True)
print(check.stdout+check.stderr)
if check.returncode:
    shutil.copy2(backup/config.name,config)
    if (backup/snippet.name).exists(): shutil.copy2(backup/snippet.name,snippet)
    else: snippet.unlink()
    raise SystemExit('Validation failed; restored prior routing')
subprocess.run(['systemctl','reload','nginx'],check=True)
print('Installed Mileage-only route; backup:',backup)
