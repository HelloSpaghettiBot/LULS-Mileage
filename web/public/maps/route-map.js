/* Bundled with Leaflet 1.9.4. Only an explicitly opened map loads visible OSM tiles. */
(() => {
  'use strict';
  let map, layers, bounds;
  const status = document.getElementById('status');
  function fit() { if (bounds && bounds.isValid()) map.fitBounds(bounds, {padding:[30,30],maxZoom:16,animate:false}); }
  window.setRoute = data => {
    try {
      const segments = (data.segments || []).slice(0,1000).map(segment => segment.filter(p => Array.isArray(p) && p.length === 2 && Number.isFinite(p[0]) && Number.isFinite(p[1]) && Math.abs(p[0]) <= 180 && Math.abs(p[1]) <= 90).map(p => [p[1],p[0]])).filter(s => s.length);
      const points = segments.flat();
      if (!points.length || points.length > 50000) throw Error('No usable route points.');
      if (!map) {
        map = L.map('map', {zoomAnimation:false,fadeAnimation:false,attributionControl:true});
        L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {maxZoom:19,updateWhenIdle:true,keepBuffer:0,attribution:'© <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors · <a href="https://www.openstreetmap.org/fixthemap" target="_blank" rel="noopener">Fix the map</a>'}).on('tileerror',()=>{status.textContent='Map tiles unavailable. The route line remains available.';}).addTo(map);
        layers = L.layerGroup().addTo(map);
        L.control.scale({imperial:true,metric:true}).addTo(map);
      }
      layers.clearLayers();
      segments.forEach(segment => L.polyline(segment,{color:data.estimated?'#6655b8':'#007c65',weight:5,dashArray:data.estimated?'8 6':undefined}).addTo(layers));
      L.circleMarker(points[0],{radius:7,color:'#fff',weight:2,fillColor:'#007c65',fillOpacity:1}).bindTooltip('Start').addTo(layers);
      L.circleMarker(points[points.length-1],{radius:6,color:'#fff',weight:2,fillColor:'#c43b46',fillOpacity:1}).bindTooltip('Finish').addTo(layers);
      bounds = L.latLngBounds(points); map.invalidateSize(); fit();
      status.textContent = data.estimated ? 'Estimated road route · not recorded GPS' : 'Recorded route · gaps are left unconnected';
      document.getElementById('map').dataset.routeReady='true';
    } catch (error) { status.textContent = 'Route map unavailable. Your saved mileage is unchanged.'; }
  };
  document.getElementById('fit').addEventListener('click',fit);
  window.addEventListener('message',event => {
    if (event.source === parent && event.origin === location.origin && event.data?.type === 'luls-route') window.setRoute(event.data);
  });
})();
