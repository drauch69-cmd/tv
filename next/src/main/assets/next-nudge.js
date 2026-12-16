// The hidden search's nudge (ported from Sports' StreamSniffer): mutes and starts videos, presses common play buttons,
// and reports the page's videos and where its player is ({v:[{src,dur,ready}], iw, px, py, kind, fh}).
(function(){
  var out=[];
  document.querySelectorAll('video').forEach(function(v){
    try{ v.muted=true; var p=v.play(); if(p&&p.catch)p.catch(function(){}); }catch(e){}
    var s=v.currentSrc||v.src||'';
    out.push({src:s, dur:(isFinite(v.duration)?v.duration:null), ready:v.readyState});
  });
  ['.vjs-big-play-button','.jw-icon-display','.jw-display-icon-container',
   '.plyr__control--overlaid','.fp-play','.play-button','.playbtn','#play',
   'button[aria-label="Play"]','button[title="Play"]','[class*="play-btn"]']
  .forEach(function(sel){
    document.querySelectorAll(sel).forEach(function(e){ try{e.click();}catch(x){} });
  });
  // The player: the biggest video or frame on screen. A frame that is lazy or only partly on
  // screen counts too (the page is scrolled to show it); with no frame yet, a player box
  // (e.g. div#videoPlayer, .player-container) stands in so the tap still lands on it.
  var vis=function(e){
    var cs=getComputedStyle(e);
    if(cs.visibility==='hidden'||cs.display==='none')return false;
    for(var pn=e;pn&&pn!==document.body;pn=pn.parentElement){var pp=getComputedStyle(pn).position;if(pp==='fixed'||pp==='sticky')return false;}
    return true;
  };
  var pick=function(sel,minA,landscape,weight){
    var b=null,ba=0;
    document.querySelectorAll(sel).forEach(function(e){
      if(!vis(e))return;
      var r=e.getBoundingClientRect(), a=r.width*r.height;
      if(landscape&&r.width/r.height<1.1)return; // a tall narrow panel (chat) is not the player
      if(r.width<200||r.height<120||a<minA)return;
      var s=weight?a*weight(e,r):a;
      if(s>ba){ba=s;b=e;}
    });
    return b;
  };
  // Frames: a video-shaped one (16:9-ish, 1.3-2.4) beats a squarer one (a chat box stacked under the player
  // on a narrow page is wider than tall but nearly square), and one allowed to autoplay or play protected
  // video beats one that isn't. Size decides between equals.
  var frameWeight=function(e,r){
    var ar=r.width/r.height, w=(ar>=1.3&&ar<=2.4)?1:0.15;
    if(/autoplay|encrypted-media/i.test(e.getAttribute('allow')||''))w*=2;
    return w;
  };
  var kind='video', el=pick('video',40000);
  if(!el){ el=pick('iframe',40000,true,frameWeight); kind='frame'; }
  if(!el){
    kind='box';
    ['#videoPlayer','#player','.iframe-placeholder','.player-container','.video-player','[class*="player-wrap" i]','[id*="player" i]']
    .some(function(sel){ var e=pick(sel,60000,true); if(e&&e.getBoundingClientRect().height<=innerHeight*1.2){el=e;return true;} return false; });
  }
  var res={v:out, iw:innerWidth};
  if(el){
    var r=el.getBoundingClientRect();
    var L=Math.max(0,r.left),T=Math.max(0,r.top),R=Math.min(innerWidth,r.right),B=Math.min(innerHeight,r.bottom);
    var shown=(R>L&&B>T)?(R-L)*(B-T):0;
    if(shown<0.6*r.width*r.height){
      try{el.scrollIntoView({block:'center',inline:'center'});}catch(x){}
      r=el.getBoundingClientRect();
      L=Math.max(0,r.left);T=Math.max(0,r.top);R=Math.min(innerWidth,r.right);B=Math.min(innerHeight,r.bottom);
    }
    if(R>L&&B>T){
      res.px=(L+R)/2; res.py=(T+B)/2; res.kind=kind;
      if(kind==='frame'){ try{ res.fh=new URL(el.src||el.getAttribute('data-src')||'',location.href).hostname; }catch(x){ res.fh=''; } }
    }
  }
  return JSON.stringify(res);
})()
