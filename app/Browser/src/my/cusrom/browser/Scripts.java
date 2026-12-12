package my.cusrom.browser;

import org.json.JSONObject;

/**
 * Skrip yang disuntik ke laman. Ditulis sendiri untuk CusRom. Dijalankan sebelum skrip laman jika
 * WebView menyokong DOCUMENT_START_SCRIPT, jika tidak secepat mungkin selepas navigasi bermula.
 */
final class Scripts {
    private Scripts() { }

    /** Skrip gabungan untuk tetapan semasa (dibina semula bila tetapan berubah). */
    static String start(boolean yt, int img, int vid, boolean gpc, boolean bg, boolean fs) {
        JSONObject cfg = new JSONObject();
        try {
            cfg.put("yt", yt).put("img", img).put("vid", vid).put("gpc", gpc).put("bg", bg).put("fs", fs);
        } catch (Exception ignored) { }
        return "(function(C){if(window.__cusrom)return;window.__cusrom=1;\n" + BODY + "\n})(" + cfg + ");";
    }

    private static final String BODY = String.join("\n",
        "var H=location.hostname;",
        // --- Main di latar: laman sentiasa nampak "kelihatan" (YouTube dsb. menjeda bila tersorok),
        //     dan keadaan media dilaporkan ke browser (CusBg) untuk pemberitahuan/sesi media
        "if(C.bg){try{var D=Document.prototype;",
        " Object.defineProperty(D,'hidden',{get:function(){return false},configurable:true});",
        " Object.defineProperty(D,'webkitHidden',{get:function(){return false},configurable:true});",
        " Object.defineProperty(D,'visibilityState',{get:function(){return 'visible'},configurable:true});",
        " Object.defineProperty(D,'webkitVisibilityState',{get:function(){return 'visible'},configurable:true});",
        " var blk=function(e){e.stopImmediatePropagation();};",
        " ['visibilitychange','webkitvisibilitychange'].forEach(function(n){window.addEventListener(n,blk,true);document.addEventListener(n,blk,true);});",
        "}catch(e){}}",
        // --- Keadaan media ke browser (main di latar, penggalak video, skrin penuh landskap)
        "var bestV=function(){var b=null,ba=0,vs=document.querySelectorAll('video');for(var i=0;i<vs.length;i++){var v=vs[i];",
        " if(v.paused||v.ended||!v.videoWidth)continue;var r=v.getBoundingClientRect(),a=r.width*r.height;if(a>ba){ba=a;b=v;}}return b;};",
        "if(window.CusBg&&window.top===window){var rq=0,rep=function(){rq=0;var ps=false;",
        " var ms=document.querySelectorAll('video,audio');for(var i=0;i<ms.length;i++){var m=ms[i];if(!m.paused&&!m.ended&&!m.muted&&m.volume>0)ps=true;}",
        " var t='';try{var md=navigator.mediaSession&&navigator.mediaSession.metadata;if(md)t=md.title||'';}catch(e){}",
        " try{CusBg.media(ps,t||document.title||'',!!bestV());}catch(e){}};",
        " ['play','playing','pause','ended','emptied','volumechange'].forEach(function(n){document.addEventListener(n,function(){if(!rq)rq=setTimeout(rep,50);},true);});}",
        // --- Skrin penuh video: pemain sebenar (YouTube) atau elemen video
        "var fsEl=function(v){return v.closest('#movie_player,.html5-video-player,.video-js,.jwplayer,.plyr')||v;};",
        "window.__cusFs=function(){var v=bestV();if(!v||document.fullscreenElement)return !!document.fullscreenElement;",
        " try{var p=fsEl(v).requestFullscreen();if(p&&p.catch)p.catch(function(){});}catch(e){}return false;};",
        // tekan main dalam landskap: terus skrin penuh (ada aktivasi pengguna dari ketikan)
        "if(C.fs&&window.top===window){document.addEventListener('play',function(e){var v=e.target;",
        " if(!v||v.tagName!=='VIDEO'||innerWidth<=innerHeight||document.fullscreenElement)return;",
        " if(navigator.userActivation&&!navigator.userActivation.isActive)return;",
        " var r=v.getBoundingClientRect();if(r.width*r.height<innerWidth*innerHeight*0.15)return;",
        " try{var p=fsEl(v).requestFullscreen();if(p&&p.catch)p.catch(function(){});}catch(x){}},true);}",
        // putar ke landskap tanpa ketikan: requestFullscreen ditolak, jadi pemain dibesarkan memenuhi skrin
        "window.__cusPseudo=function(on){var st=document.getElementById('__cusfs_css');",
        " if(!on){if(st)st.remove();var o=document.querySelectorAll('.__cusfs,.__cusfsa');for(var i=0;i<o.length;i++)o[i].classList.remove('__cusfs','__cusfsa');",
        "  document.documentElement.classList.remove('__cusfsh');return false;}",
        " var v=bestV();if(!v)return false;var el=fsEl(v);",
        " if(!st){st=document.createElement('style');st.id='__cusfs_css';st.textContent=",
        "  '.__cusfs{position:fixed!important;left:0!important;top:0!important;right:0!important;bottom:0!important;width:100vw!important;height:100vh!important;'+",
        "  'max-width:none!important;max-height:none!important;margin:0!important;padding:0!important;z-index:2147483647!important;background:#000!important;transform:none!important}'+",
        "  '.__cusfs video,video.__cusfs{width:100%!important;height:100%!important;left:0!important;top:0!important;object-fit:contain!important}'+",
        "  '.__cusfsa{transform:none!important;filter:none!important;contain:none!important;will-change:auto!important;perspective:none!important}'+",
        "  'html.__cusfsh,html.__cusfsh body{overflow:hidden!important}';(document.head||document.documentElement).appendChild(st);}",
        " el.classList.add('__cusfs');for(var a=el.parentElement;a&&a!==document.documentElement;a=a.parentElement)a.classList.add('__cusfsa');",
        " document.documentElement.classList.add('__cusfsh');try{window.dispatchEvent(new Event('resize'));}catch(e){}return true;};",
        // --- Global Privacy Control
        "if(C.gpc){try{Object.defineProperty(Navigator.prototype,'globalPrivacyControl',{get:function(){return true},configurable:true});}catch(e){}}",
        // --- YouTube: buang data iklan dari respons pemain
        "var isYT=/(^|\\.)youtube\\.com$/.test(H)||/(^|\\.)youtube-nocookie\\.com$/.test(H);",
        "if(C.yt&&isYT){",
        " var K=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams'];",
        " var strip=function(o,d){try{if(!o||typeof o!=='object'||d>4)return o;",
        "  for(var i=0;i<K.length;i++){if(K[i] in o){try{delete o[K[i]];}catch(e){o[K[i]]=undefined;}}}",
        "  if(o.playerResponse)strip(o.playerResponse,d+1);",
        "  if(Array.isArray(o)){for(var j=0;j<o.length&&j<8;j++)strip(o[j],d+1);}",
        "  if(o.response)strip(o.response,d+1);",
        " }catch(e){}return o;};",
        " var jp=JSON.parse;JSON.parse=function(){var r=jp.apply(this,arguments);return strip(r,0);};",
        " try{var v;Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,",
        "  get:function(){return v},set:function(x){v=strip(x,0)}});}catch(e){}",
        " var of=window.fetch;if(of){window.fetch=function(a,b){var u=(a&&a.url)||String(a);",
        "  var p=of.apply(this,arguments);if(!/\\/youtubei\\/v1\\/(player|next|reel)/.test(u))return p;",
        "  return p.then(function(r){return r.clone().text().then(function(t){try{var j=strip(jp(t),0);",
        "   return new Response(JSON.stringify(j),{status:r.status,statusText:r.statusText,headers:r.headers});",
        "  }catch(e){return r;}}).catch(function(){return r;});});};}",
        " var css='ytd-ad-slot-renderer,ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,'+",
        "  'ytd-promoted-sparkles-web-renderer,ytd-in-feed-ad-layout-renderer,ytm-promoted-video-renderer,'+",
        "  '.ytp-ad-overlay-container,ytd-banner-promo-renderer,ytm-statement-banner-renderer,'+",
        "  'ad-slot-renderer,ytd-player-legacy-desktop-watch-ads-renderer{display:none!important}';",
        " var addCss=function(){var s=document.createElement('style');s.textContent=css;(document.head||document.documentElement).appendChild(s);};",
        " if(document.documentElement)addCss();else document.addEventListener('DOMContentLoaded',addCss);",
        // jaring keselamatan: iklan yang terlepas dilangkau terus
        " setInterval(function(){var a=document.querySelector('.ad-showing video,.ad-interrupting video');",
        "  if(a&&isFinite(a.duration)&&a.duration>0){a.muted=true;a.currentTime=a.duration;}",
        "  var s=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');if(s)s.click();",
        " },400);",
        "}",
        // --- Imej: Rendah/Sederhana = pilih calon srcset terkecil, tunda imej luar skrin
        "if(C.img===1||C.img===2){var SZ=C.img===1?'160px':'480px';",
        " var fix=function(n){if(n.tagName==='IMG'){if(n.srcset||n.getAttribute('srcset'))n.sizes=SZ;if(!n.getAttribute('loading'))n.loading='lazy';}",
        "  else if(n.tagName==='SOURCE'&&n.srcset){n.sizes=SZ;}};",
        // hanya nod yang ditambah; carian dalam nod hanya jika ia ada anak (DOM berat seperti
        // TodoMVC/Speedometer menambah ratusan nod sekali gus)
        " new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var a=ms[i].addedNodes;",
        "  for(var j=0;j<a.length;j++){var n=a[j];if(n.nodeType!==1)continue;fix(n);",
        "   if(n.firstElementChild){var l=n.getElementsByTagName('img');for(var k=0;k<l.length;k++)fix(l[k]);",
        "    l=n.getElementsByTagName('source');for(k=0;k<l.length;k++)fix(l[k]);}}}})",
        " .observe(document.documentElement||document,{childList:true,subtree:true});}",
        // --- Video: Tiada = jangan pramuat/main automatik; Rendah/Sederhana = hadkan kualiti YouTube
        "if(C.vid===0){var stop=function(v){try{v.preload='none';v.autoplay=false;v.removeAttribute('autoplay');",
        "  if(!v.__cusok){v.pause();v.addEventListener('play',function(){v.__cusok=1;},{once:true});}}catch(e){}};",
        // dahulu: querySelectorAll('video') seluruh dokumen pada setiap perubahan DOM; kini hanya nod baharu
        " var chk=function(n){if(n.tagName==='VIDEO'){if(!n.__cusok)stop(n);return;}",
        "  if(n.firstElementChild){var l=n.getElementsByTagName('video');for(var k=0;k<l.length;k++)if(!l[k].__cusok)stop(l[k]);}};",
        " new MutationObserver(function(ms){for(var i=0;i<ms.length;i++){var a=ms[i].addedNodes;",
        "  for(var j=0;j<a.length;j++)if(a[j].nodeType===1)chk(a[j]);}})",
        " .observe(document.documentElement||document,{childList:true,subtree:true});",
        " if(document.documentElement)chk(document.documentElement);}",
        "if((C.vid===1||C.vid===2)&&isYT){var Q=C.vid===1?'large':'hd720';",
        " setInterval(function(){var p=document.getElementById('movie_player');",
        "  if(p&&p.setPlaybackQualityRange&&p.__cusq!==Q){try{p.setPlaybackQualityRange(Q,Q);p.__cusq=Q;}catch(e){}}},1000);}"
    );

    /** Masukkan CSS sembunyi iklan (kosmetik) ke laman. */
    static String hideCss(String css) {
        return "(function(c){var s=document.getElementById('__cus_hide');if(!s){s=document.createElement('style');"
                + "s.id='__cus_hide';(document.head||document.documentElement).appendChild(s);}if(s.textContent!==c)s.textContent=c;})("
                + JSONObject.quote(css) + ");";
    }
}
