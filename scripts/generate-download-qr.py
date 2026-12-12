"""Create the download QR with the project's existing report/Pillow dependencies."""
import sys
from pathlib import Path
from urllib.parse import urlparse
from PIL import Image, ImageDraw
from reportlab.graphics.barcode.qrencoder import QRCode, QRErrorCorrectLevel
url, output=sys.argv[1:]
parsed=urlparse(url)
if parsed.scheme!='https' or parsed.hostname not in ('luls.lol','github.com'): raise SystemExit('Use an approved HTTPS download URL')
code=QRCode(version=None,errorCorrectLevel=QRErrorCorrectLevel.M);code.addData(url);code.make()
modules=code.getModuleCount(); scale=12; margin=4
image=Image.new('RGB',((modules+2*margin)*scale,)*2,'white');draw=ImageDraw.Draw(image)
for row in range(modules):
    for col in range(modules):
        if code.isDark(row,col):
            x=(col+margin)*scale;y=(row+margin)*scale
            draw.rectangle((x,y,x+scale-1,y+scale-1),fill='black')
image.save(Path(output),'PNG')
print('QR created for '+url)
