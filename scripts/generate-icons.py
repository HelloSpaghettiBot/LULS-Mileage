from pathlib import Path
from PIL import Image, ImageDraw
root = Path(__file__).resolve().parents[1] / 'web/public'
for size in (180, 192, 512):
    image = Image.new('RGB', (size, size), '#102c27')
    draw = ImageDraw.Draw(image)
    def scale(points): return [(round(x * size / 192), round(y * size / 192)) for x, y in points]
    draw.polygon(scale([(55, 137), (55, 55), (75, 55), (75, 117), (137, 117), (137, 137)]), fill='#c5efb3')
    draw.line(scale([(102, 55), (137, 90)]), fill='#83d5c2', width=round(size * 12 / 192))
    draw.line(scale([(102, 90), (137, 55)]), fill='#83d5c2', width=round(size * 12 / 192))
    image.save(root / f'icon-{size}.png')
