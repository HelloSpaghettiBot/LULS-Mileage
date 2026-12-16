import {jsPDF} from 'jspdf';
import {type Trip,distance,distanceDecimal,reimbursementMinor} from './domain';

export function businessPDF(input:Trip[],period:string):Blob{
  const trips=input.filter(t=>!t.deleted&&t.classification==='business').sort((a,b)=>a.started_at.localeCompare(b.started_at));
  if(!trips.length)throw Error('There are no business drives in this report period.');
  const doc=new jsPDF({unit:'pt',format:'a4'});let y=42,page=0;
  const money=(c:number)=>'$'+(c/100).toFixed(2),miles=(m:number)=>(m/1609.344).toFixed(2);
  const mileage=(t:Trip)=>reimbursementMinor(distanceDecimal(t),t.rate),total=(t:Trip)=>mileage(t)+(t.parking_minor||0)+(t.tolls_minor||0);
  // Standard PDF fonts use Latin-1. Keep output legible for unsupported glyphs.
  const printable=(s:string)=>s.replaceAll('→',' -> ').replaceAll('×',' x ').replaceAll('·',' / ').normalize('NFKD').replace(/[\u0300-\u036f]/g,'').replace(/[^\x20-\x7e\xa0-\xff]/g,'?');
  const next=()=>{if(page)doc.addPage();page++;y=42;doc.setFont('helvetica','bold').setFontSize(17).text('LULS Mileage - Business report',36,y);doc.setFont('helvetica','normal').setFontSize(10);y+=20;doc.text(`Generated ${new Date().toISOString()} / Page ${page}`,36,y);y+=20;};
  const line=(s:string)=>{const rows:string[]=doc.splitTextToSize(printable(s),523);for(const row of rows){if(y>785)next();doc.text(row,36,y);y+=15;}};
  next();line(`Period: ${period} / ${Intl.DateTimeFormat().resolvedOptions().timeZone}`);
  line(`${trips.length} business drives / ${miles(trips.reduce((sum,t)=>sum+distance(t),0))} total miles`);
  line(`Mileage reimbursement: ${money(trips.reduce((s,t)=>s+mileage(t),0))}`);
  line(`Parking: ${money(trips.reduce((s,t)=>s+(t.parking_minor||0),0))} / Tolls: ${money(trips.reduce((s,t)=>s+(t.tolls_minor||0),0))}`);
  doc.setFont('helvetica','bold');line(`TOTAL REIMBURSEMENT: ${money(trips.reduce((s,t)=>s+total(t),0))}`);doc.setFont('helvetica','normal');
  line("Amounts use each drive's saved USD/mile rate; each mileage amount rounds to cents.");
  trips.forEach((t,i)=>{if(y>660)next();y+=12;doc.setFont('helvetica','bold');line(`Drive ${i+1} / ${new Date(t.started_at).toLocaleString()}`);doc.setFont('helvetica','normal');
    line(`To: ${new Date(t.ended_at).toLocaleString()}`);line(`${t.origin||'Recorded start'} -> ${t.destination||'Recorded end'}`);line(`Purpose: ${t.purpose||'Not entered'}`);
    line(`${miles(distance(t))} miles x $${t.rate}/mile = ${money(mileage(t))}`);line(`Parking ${money(t.parking_minor||0)} + Tolls ${money(t.tolls_minor||0)} / Total ${money(total(t))}`);
    line(`Source: ${t.source.replaceAll('_',' ')}${t.planned_route?.round_trip?' / Round trip (both legs included)':''}`);
  });y+=12;line('Employer reimbursement estimate; classification does not establish tax eligibility.');line('Corrected distance is used when supplied. GPS coverage gaps are excluded.');
  return new Blob([doc.output('arraybuffer')],{type:'application/pdf'});
}
