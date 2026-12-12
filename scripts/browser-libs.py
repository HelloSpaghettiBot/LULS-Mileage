"""Project-local Ubuntu browser libraries; does not install system packages."""
from pathlib import Path
import subprocess
root = Path.home() / 'luls-mileage-dev/tools'
packages = root / 'browser-packages'; extracted = root / 'browser-root'
packages.mkdir(exist_ok=True); extracted.mkdir(exist_ok=True)
if not (extracted / '.ready').exists():
    names = ['libnss3', 'libnspr4', 'libatk1.0-0t64', 'libatk-bridge2.0-0t64', 'libcups2t64',
             'libdrm2', 'libxcb1', 'libxkbcommon0', 'libatspi2.0-0t64', 'libx11-6', 'libxcomposite1',
             'libxdamage1', 'libxext6', 'libxfixes3', 'libxrandr2', 'libgbm1', 'libexpat1', 'libasound2t64',
             'libpango-1.0-0', 'libpangocairo-1.0-0', 'libcairo2', 'libglib2.0-0t64', 'libfontconfig1',
             'libfreetype6', 'libxrender1', 'libxau6', 'libxdmcp6', 'libpixman-1-0', 'libthai0',
             'libharfbuzz0b', 'libfribidi0', 'libdatrie1', 'libxshmfence1', 'libwayland-server0', 'fonts-dejavu-core']
    subprocess.run(['apt-get', 'download', *names], cwd=packages, check=True)
    for package in packages.glob('*.deb'): subprocess.run(['dpkg-deb', '-x', str(package), str(extracted)], check=True)
    (extracted / '.ready').touch()
(root / 'font-cache').mkdir(exist_ok=True)
(root / 'fonts.conf').write_text(f'<fontconfig><dir>{extracted}/usr/share/fonts</dir><dir>/usr/share/fonts</dir><cachedir>{root}/font-cache</cachedir></fontconfig>')
print('Project-local browser libraries ready; no system packages installed.')
