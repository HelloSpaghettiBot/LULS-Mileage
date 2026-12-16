"""Generate the stable APK download QR with the build-tool qrcode package."""
from pathlib import Path
from urllib.parse import urlparse
import sys,struct,zlib
import qrcode
url,output=sys.argv[1:];parsed=urlparse(url)
if parsed.scheme!='https' or parsed.hostname not in ('luls.lol','github.com'):raise SystemExit('Use an approved HTTPS URL')
qr=qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_M,border=4);qr.add_data(url);qr.make(fit=True)
matrix=qr.get_matrix();scale=8;size=len(matrix)*scale
raw=b''.join(b'\x00'+bytes(0 if matrix[y//scale][x//scale] else 255 for x in range(size)) for y in range(size))
def chunk(tag,data):return struct.pack('>I',len(data))+tag+data+struct.pack('>I',zlib.crc32(tag+data)&0xffffffff)
png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',size,size,8,0,0,0,0))+chunk(b'IDAT',zlib.compress(raw))+chunk(b'IEND',b'')
Path(output).write_bytes(png);print('Created QR for '+url)
