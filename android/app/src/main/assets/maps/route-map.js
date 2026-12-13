/* Leaflet 1.9.4, visible OSM tiles only. No background downloads. */
(() => {
 'use strict'; let map,layers,bounds,following=true,lastKey='';
 const status=document.getElementById('status');
 function fit(){following=true;if(bounds&&bounds.isValid())map.fitBounds(bounds,{padding:[28,28],maxZoom:16,animate:false});}
 window.setRoute=data=>{
  try{
   const segments=(data.segments||[]).slice(0,1000).map(s=>s.filter(p=>Array.isArray(p)&&p.length===2&&Number.isFinite(p[0])&&Number.isFinite(p[1])&&Math.abs(p[0])<=180&&Math.abs(p[1])<=90).map(p=>[p[1],p[0]])).filter(s=>s.length);
   const points=segments.flat();if(points.length>50000)throw Error('Route too large');
   const position=data.position;const located=position&&Number.isFinite(position.lat)&&Number.isFinite(position.lon)&&Math.abs(position.lat)<=90&&Math.abs(position.lon)<=180;
   if(!map){map=L.map('map',{zoomAnimation:false,fadeAnimation:false});L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,updateWhenIdle:true,keepBuffer:0,attribution:'© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors · <a href="https://www.openstreetmap.org/fixthemap" target="_blank" rel="noopener">Fix the map</a>'}).on('tileerror',()=>{status.textContent='Map tiles unavailable. Check your connection.';}).addTo(map);layers=L.layerGroup().addTo(map);L.control.scale({imperial:true,metric:true}).addTo(map);map.on('dragstart',()=>{following=false;});}
   if(lastKey!==data.viewKey){following=true;lastKey=data.viewKey;}
   layers.clearLayers();
   segments.forEach(s=>L.polyline(s,{color:data.estimated?'#6655b8':'#007c65',weight:5,dashArray:data.estimated?'8 6':undefined}).addTo(layers));
   if(points.length){L.circleMarker(points[0],{radius:7,color:'#fff',weight:2,fillColor:'#007c65',fillOpacity:1}).bindTooltip('Departure').addTo(layers);L.circleMarker(points[points.length-1],{radius:6,color:'#fff',weight:2,fillColor:'#c43b46',fillOpacity:1}).bindTooltip('Destination').addTo(layers);bounds=L.latLngBounds(points);}
   else if(located){const here=[position.lat,position.lon];L.circle(here,{radius:Math.min(1000,Math.max(5,position.accuracy||15)),color:'#3189e8',weight:1,fillOpacity:0.12}).addTo(layers);L.circleMarker(here,{radius:7,color:'#fff',weight:3,fillColor:'#2183e7',fillOpacity:1}).bindTooltip('Your GPS location').addTo(layers);bounds=L.latLngBounds([here]);}
   else bounds=null;
   map.invalidateSize();if(following){if(bounds)fit();else map.setView([20,0],2,{animate:false});}
   status.textContent=points.length?(data.estimated?'Estimated road route':'Recorded GPS route · gaps stay unconnected'):located?'Your current GPS location':'Waiting for GPS · enable location to center the map';
   document.getElementById('map').dataset.routeReady='true';
  }catch(error){status.textContent='Map unavailable. Your saved mileage is unchanged.';}
 };
 document.getElementById('fit').addEventListener('click',fit);
 window.addEventListener('message',e=>{if(e.source===parent&&e.origin===location.origin&&e.data?.type==='luls-route')window.setRoute(e.data);});
})();
