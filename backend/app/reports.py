import csv
import io
from decimal import Decimal, ROUND_HALF_UP

METERS_PER_MILE = Decimal('1609.344')
def effective_m(trip):
    return Decimal(trip['corrected_m']) if trip.get('corrected_m') is not None else Decimal(trip.get('measured_m', '0')) + Decimal(trip.get('estimated_m', '0'))

def reimbursement_minor(meters, rate):
    return int((Decimal(str(meters)) / METERS_PER_MILE * Decimal(str(rate)) * 100).quantize(Decimal('1'), rounding=ROUND_HALF_UP))

def snapshot(trips):
    rows = []
    for trip, revision in trips:
        meters = effective_m(trip)
        amount = reimbursement_minor(meters, trip.get('rate', '0'))
        # A manager gets these explicit business fields; never raw routes, private notes or personal trips.
        rows.append({
            'id': trip['id'], 'revision': revision, 'date': trip['started_at'],
            'origin': trip.get('origin', ''), 'destination': trip.get('destination', ''),
            'purpose': trip.get('purpose', ''), 'vehicle_id': trip.get('vehicle_id', ''),
            'source': trip.get('source', 'manual'), 'round_trip': bool((trip.get('planned_route') or {}).get('round_trip', False)),
            'distance_m': str(meters), 'rate_per_mile': str(trip.get('rate', '0')),
            'mileage_minor': amount, 'parking_minor': trip.get('parking_minor', 0),
            'tolls_minor': trip.get('tolls_minor', 0), 'gap_count': trip.get('gap_count', 0),
        })
    return {'calculation_version': 1, 'currency': 'USD', 'rows': rows,
            'distance_m': str(sum((Decimal(row['distance_m']) for row in rows), Decimal(0))),
            'total_minor': sum(row['mileage_minor'] + row['parking_minor'] + row['tolls_minor'] for row in rows)}

def safe_cell(value):
    value = str(value)
    return "'" + value if value.lstrip().startswith(('=', '+', '-', '@', '\t', '\r')) else value

def export(report, format):
    data = report.snapshot
    columns = ['date', 'origin', 'destination', 'purpose', 'distance_m', 'source', 'round_trip', 'rate_per_mile', 'mileage_minor', 'parking_minor', 'tolls_minor', 'gap_count']
    rows = [[safe_cell(row.get(c, '')) for c in columns] for row in data['rows']]
    if format == 'csv':
        out = io.StringIO(newline=''); writer = csv.writer(out); writer.writerow(columns); writer.writerows(rows)
        return out.getvalue().encode('utf-8-sig'), 'text/csv'
    if format == 'xlsx':
        from openpyxl import Workbook
        book = Workbook(); sheet = book.active; sheet.title = 'Mileage'; sheet.append(columns)
        for row in rows: sheet.append(row)
        sheet.freeze_panes = 'A2'; sheet.auto_filter.ref = sheet.dimensions
        out = io.BytesIO(); book.save(out)
        return out.getvalue(), 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'
    if format == 'pdf':
        from reportlab.pdfgen import canvas
        out = io.BytesIO(); pdf = canvas.Canvas(out)
        pdf.setTitle('LULS Mileage report'); pdf.drawString(40, 800, 'LULS Mileage — business report')
        pdf.drawString(40, 780, f"Report {report.id} | {report.status}")
        pdf.drawString(40, 760, f"{data['distance_m']} meters | USD {Decimal(data['total_minor']) / 100:.2f}")
        y = 730
        for row in data['rows']:
            for text in [row['date'][:10] + '  ' + row['distance_m'] + ' m  ' + row['purpose'], row['origin'] + ' -> ' + row['destination'] + (' (round trip)' if row.get('round_trip') else '') + (' [estimate]' if row.get('source') == 'estimated' else '')]:
                if y < 55: pdf.showPage(); y = 800
                pdf.drawString(40, y, text[:110]); y -= 16
            y -= 10
        pdf.save(); return out.getvalue(), 'application/pdf'
    raise ValueError('Unknown format')
