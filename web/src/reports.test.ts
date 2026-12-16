import {describe,it,expect} from 'vitest';
import {businessPDF} from './reports';
import {newTrip} from './domain';
describe('local PDF',()=>{
  it('includes exact rates, expenses and totals while excluding private data',async()=>{
    const business={...newTrip(),classification:'business' as const,corrected_m:'16093.44',rate:'0.725',parking_minor:250,tolls_minor:125,origin:'Workshop',destination:'Client',purpose:'Service visit',notes:'PRIVATE-NOTE'};
    const personal={...business,id:crypto.randomUUID(),classification:'personal' as const,origin:'PRIVATE-PLACE'};
    const pdf=await businessPDF([business,personal,{...business,id:crypto.randomUUID(),deleted:true,origin:'DELETED-PLACE'}],'All dates').text();
    expect(pdf.startsWith('%PDF-')).toBe(true);expect(pdf).toContain('10.00 miles x $0.725/mile = $7.25');expect(pdf).toContain('TOTAL REIMBURSEMENT: $11.00');
    expect(pdf).toContain('Parking $2.50 + Tolls $1.25');expect(pdf).not.toContain('PRIVATE-NOTE');expect(pdf).not.toContain('PRIVATE-PLACE');expect(pdf).not.toContain('DELETED-PLACE');
  });
  it('paginates long reports and rejects an empty business selection',async()=>{
    expect(()=>businessPDF([],'All')).toThrow();const t={...newTrip(),classification:'business' as const};
    const pdf=await businessPDF(Array.from({length:40},(_,i)=>({...t,id:String(i),origin:'Origin '.repeat(30)})),'All').text();expect(pdf).toContain('/Type /Pages');expect(pdf).toContain('Drive 40');
  });
});
