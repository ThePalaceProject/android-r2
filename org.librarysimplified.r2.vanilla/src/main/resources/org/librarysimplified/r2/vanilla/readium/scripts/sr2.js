"use strict";(()=>{var M=Object.defineProperty;var _=Object.getOwnPropertySymbols;var k=Object.prototype.hasOwnProperty,U=Object.prototype.propertyIsEnumerable;var A=(t,e,n)=>e in t?M(t,e,{enumerable:!0,configurable:!0,writable:!0,value:n}):
t[e]=n,L=(t,e)=>{for(var n in e||(e={}))k.call(e,n)&&A(t,n,e[n]);if(_)for(var n of _(
e))U.call(e,n)&&A(t,n,e[n]);return t};function o(t,e){if(t==null)throw new Error("Expression "+e+" evaluated t\
o null or undefined.");return t}var m=class t{constructor(e,n,i){this.startX=0;this.startY=0;this.timeStart=
Date.now();this.singleTouch=!1;this.imageTarget=null;this.availWidth=o(e,
"AvailWidth"),this.availHeight=o(n,"AvailHeight"),this.onTapLeft=o(i.onTapLeft,
"OnTapLeft"),this.onTapRight=o(i.onTapRight,"OnTapRight"),this.onSwipeLeft=
o(i.onSwipeLeft,"OnSwipeLeft"),this.onSwipeRight=o(i.onSwipeRight,"OnSwi\
peRight"),this.onImageTap=i.onImageTap}onTouchStart(e){this.timeStart=Date.
now(),this.imageTarget=null;let n=e.target;if(n instanceof Element){let r=n.
nodeName.toUpperCase();if(r==="A"){this.singleTouch=!1;return}this.onImageTap!==
void 0&&(r==="IMG"||r==="SVG")&&(this.imageTarget=n)}this.singleTouch=e.
touches.length===1;let i=e.changedTouches[0];i&&(this.startX=i.screenX%this.
availWidth,this.startY=i.screenY%this.availHeight)}imageSrc(e){let n=e.src;
return typeof n=="string"&&n.length>0?n:null}onTouchEnd(e){let i=Date.now()-
this.timeStart;if(!this.singleTouch)return;let r=e.changedTouches[0];if(!r)
return;let s=Math.abs((r.screenX%this.availWidth-this.startX)/this.availWidth),
a=Math.abs((r.screenY%this.availHeight-this.startY)/this.availHeight),c=Math.
max(s,a),l=s>.25;if(i<250&&l){this.imageTarget=null,this.onSwipe(e);return}
if(c<.01){if(this.imageTarget!==null){let S=this.imageSrc(this.imageTarget);
this.imageTarget=null,S!==null&&this.onImageTap!==void 0&&this.onImageTap(
S),e.stopPropagation(),e.preventDefault();return}this.onPageMovementTap(
e,r);return}this.imageTarget=null}onMouseDown(e){this.timeStart=Date.now(),
this.imageTarget=null;let n=e.target;if(n instanceof Element){let i=n.nodeName.
toUpperCase();if(i==="A")return;this.onImageTap!==void 0&&(i==="IMG"||i===
"SVG")&&(this.imageTarget=n)}this.startX=e.screenX%this.availWidth,this.
startY=e.screenY%this.availHeight}onMouseUp(e){let n=Math.abs((e.screenX%
this.availWidth-this.startX)/this.availWidth),i=Math.abs((e.screenY%this.
availHeight-this.startY)/this.availHeight);if(Math.max(n,i)<.01){if(this.
imageTarget!==null){let a=this.imageSrc(this.imageTarget);this.imageTarget=
null,a!==null&&this.onImageTap!==void 0&&this.onImageTap(a),e.stopPropagation(),
e.preventDefault();return}this.onMousePageMovementTap(e);return}this.imageTarget=
null}onPageMovementTap(e,n){let i=n.screenX%this.availWidth/this.availWidth;
i<=.2?this.onTapLeft():i>=.8&&this.onTapRight(),e.stopPropagation(),e.preventDefault()}onSwipe(e){
let n=e.changedTouches[0];if(!n)return;(n.screenX%this.availWidth-this.startX)/
this.availWidth>0?this.onSwipeRight():this.onSwipeLeft(),e.stopPropagation(),
e.preventDefault()}onMousePageMovementTap(e){let n=e.screenX%this.availWidth/
this.availWidth;n<=.2?this.onTapLeft():n>=.8&&this.onTapRight(),e.stopPropagation(),
e.preventDefault()}static create(e){let n=window.screen.availWidth,i=window.
screen.availHeight;return new t(n,i,e)}};var H="http://www.w3.org/1999/xhtml",O="data-sr2-speech";function I(){let t=window.
SRE;return t===void 0?Promise.resolve():t.engineReady().then(()=>{let e=document.
querySelectorAll("math"),n=0;for(let i of e)B(t,i)&&(n+=1);console.log(`\
SR2 math: annotated ${n.toString()} of ${e.length.toString()} math eleme\
nts`)})}function B(t,e){var s;let n=e.parentNode;if(n===null||((s=e.parentElement)==
null?void 0:s.hasAttribute(O))===!0)return!1;let i;try{i=t.toSpeech(X(e))}catch(a){
return console.warn(`SR2 math: SRE failed on element: ${String(a)}`),!1}
if(i==="")return!1;e.setAttribute("aria-hidden","true");let r=document.createElementNS(
H,"span");return r.setAttribute("role","img"),r.setAttribute("aria-label",
`${i}, math`),r.setAttribute(O,""),e.getAttribute("display")==="block"&&
r.setAttribute("style","display:block"),n.insertBefore(r,e),r.appendChild(
e),!0}function X(t){let e=N(t);return new XMLSerializer().serializeToString(
e)}function N(t){var n;let e=document.createElementNS(o(t.namespaceURI,"\
Element namespace"),t.localName);for(let i of t.attributes)e.setAttributeNS(
i.namespaceURI,i.name,i.value);for(let i of Array.from(t.childNodes))i instanceof
Element?e.appendChild(N(i)):i.nodeType===Node.TEXT_NODE&&e.appendChild(document.
createTextNode((n=i.textContent)!=null?n:""));return e}var R=class t{constructor(e){this.subscriberNext=0;this.value=o(e,"initi\
al"),this.subscribers=new Map}static create(e){return new t(e)}valueNow(){
return this.value}set(e){let n=this.value;this.value=e,this.subscribers.
forEach(i=>{try{i(n,e)}catch(r){console.error("Subscriber failed to hand\
le value change:",r)}})}subscribe(e){let n=this.subscriberNext;++this.subscriberNext,
this.subscribers.set(n,e);try{e(this.value,this.value)}catch(i){console.
error("Subscriber failed to handle value change:",i)}return{unsubscribe:()=>{
this.subscribers.delete(n)}}}};function h(t){throw new Error("Unreachable: "+String(t))}var p=class{constructor(e,n,i){if(this.index=e,this.scrollOffset=n,this.
scrollOffsetRaw=i,this.scrollOffset<0||this.scrollOffset>1)throw Error(`\
Scroll offset ${this.scrollOffset.toString()} must be in the range [0, 1\
]`)}},v=class t{constructor(e){this.pageArray=[new p(0,0,0)],this.layout=
o(e,"Layout");let n={kind:"Initial"};this.status=R.create(n)}static create(e){
return new t(e)}statusNow(){return this.status.valueNow()}pageCount(){return this.
pageArray.length}pages(){return this.pageArray}findClosestPage(e){let n=o(
this.pageArray[0],"InitialPageNow");for(let i of this.pageArray){if(i.scrollOffset>
e)return n;n=i}return o(n,"ReturnedPageNow"),n}recompute(e,n){switch(o(e,
"DocumentWidth"),o(n,"PageWidth"),this.layout){case"SR2_FIXED":this.recomputeFixed();
break;case"SR2_REFLOWABLE":this.recomputeReflowable(e,n);break;default:h(
this.layout)}}recomputeFixed(){console.log("Recomputing pages (SR2_FIXED\
)"),this.status.set({kind:"CalculatingPages",progress:0});let e=[new p(0,
0,0)];console.log(`Recomputed pages: ${e.length.toString()}`),this.pageArray=
e,this.status.set({kind:"CalculatingPages",progress:1}),this.status.set(
{kind:"Ready"})}recomputeReflowable(e,n){console.log(`Recomputing pages \
(SR2_REFLOWABLE): ${e.toString()} / ${n.toString()}`),this.status.set({kind:"\
CalculatingPages",progress:0});let i=[],r=Math.max(0,e-n),s=0;for(let a=0;a<
r;a+=n){let c=0;r>0&&(c=a/r);let l=new p(s,c,a);++s,i.push(l),this.status.
set({kind:"CalculatingPages",progress:c})}if(i.length===0)i.push(new p(0,
0,0));else{let a=o(i[i.length-1],"LastPage");r-a.scrollOffsetRaw>=1&&i.push(
new p(s,1,r))}console.log(`Recomputed pages: ${i.length.toString()}`),this.
pageArray=i,this.status.set({kind:"CalculatingPages",progress:1}),this.status.
set({kind:"Ready"})}pagePrevious(e){return e.index===0?null:o(this.pageArray[e.
index-1],"PreviousPage")}pageNext(e){return e.index===this.pageArray.length-
1?null:o(this.pageArray[e.index+1],"NextPage")}};function x(t,e){if(typeof document.body.innerHTML=="undefined")return!1;
let n=document.body.innerHTML;return document.body.innerHTML=z(n,t,e),!0}
function z(t,e,n){let i="",r=-1,s=e.toLowerCase(),a=t.toLowerCase(),c='<\
font style="background-color:yellow;">',l="</font>";for(;t.length>0;){if(r=
a.indexOf(s,r+1),r<0){i+=t;break}if(t.lastIndexOf(">",r)>=t.lastIndexOf(
"<",r)&&a.lastIndexOf("/script>",r)>=a.lastIndexOf("<script",r)){let u,g;
n?(u=t.indexOf(c),g=t.indexOf(l)):(u=-1,g=-1),u!==-1&&g!==-1?(i+=t.substring(
0,u)+t.substring(r,e.length),t=t.substring(g+l.length)):(i+=t.substring(
0,r)+c+t.substring(r,e.length)+l,t=t.substring(r+e.length)),a=t.toLowerCase(),
r=-1}}return i}function C(t){o(t,"Settings");let e=document.documentElement,n=t.colorScheme;
switch(n){case"SR2_WHITE_ON_BLACK":{e.style.setProperty("--USER__appeara\
nce","readium-night-on");break}case"SR2_BLACK_ON_WHITE":{e.style.setProperty(
"--USER__appearance","readium-default-on");break}case"SR2_BLACK_ON_SEPIA":{
e.style.setProperty("--USER__appearance","readium-sepia-on");break}default:
h(n)}let i=t.font;switch(i){case"SR2_FONT_SERIF":{e.style.setProperty("-\
-USER__advancedSettings","readium-advanced-on"),e.style.setProperty("--U\
SER__fontOverride","readium-font-on"),e.style.setProperty("--USER__fontF\
amily","serif");break}case"SR2_FONT_SANS_SERIF":{e.style.setProperty("--\
USER__advancedSettings","readium-advanced-on"),e.style.setProperty("--US\
ER__fontOverride","readium-font-on"),e.style.setProperty("--USER__fontFa\
mily","sans-serif");break}case"SR2_FONT_OPENDYSLEXIC":{e.style.setProperty(
"--USER__advancedSettings","readium-advanced-on"),e.style.setProperty("-\
-USER__fontOverride","readium-font-on"),e.style.setProperty("--USER__fon\
tFamily","OpenDyslexic");break}case"SR2_FONT_PUBLISHER":{e.style.setProperty(
"--USER__advancedSettings",""),e.style.setProperty("--USER__fontOverride",
""),e.style.removeProperty("--USER__fontFamily");break}default:h(i)}let r=String(
t.fontSizePercent)+"%";e.style.setProperty("--USER__fontSize",r)}var Y=t=>t*t;function W(t,e,n){o(t,"element"),o(e,"target"),o(n,"duratio\
n");let i=t.scrollLeft,r=e-i,s=performance.now();function a(c){let l=c-s,
u=Math.min(l/n,1),g=Y(u),S=i+r*g;t.scrollLeft=S,l<n&&requestAnimationFrame(
a)}requestAnimationFrame(a)}console.log("SR2 initializing.");var d=v.create(epubLayout),y=o(d.pages()[0],
"InitialPage"),P=null;function q(t){o(t,"Page"),console.log(`Setting cur\
rent page to: ${JSON.stringify(t)}`),y=t}d.status.subscribe((t,e)=>{let n=e.
kind;switch(n){case"Initial":{Android.onPageSetInitial();break}case"Read\
y":{if(Android.onPageSetReady(d.pageCount()),P!==null){let i=P;P=null,f(
d.findClosestPage(i),!1)}break}case"CalculatingPages":{Android.onPageSetCalculating(
e.progress);break}default:h(n)}});function D(){return document.body.dir.
toLowerCase()==="rtl"}function f(t,e){o(t,"Page");let n=document.scrollingElement;
if(n===null){console.warn("Document scroll element is null");return}let i=D()?
-1:1,r=t.scrollOffsetRaw*i;e?W(n,r,100):n.scrollLeft=r,q(t),Android.onReadingPositionChanged(
t.scrollOffset,t.index+1,d.pageCount())}function b(){let t=d.pagePrevious(
y);t===null?Android.onWantChapterPrevious():f(t,!0)}function w(){let t=d.
pageNext(y);t===null?Android.onWantChapterNext():f(t,!0)}var T=m.create(
L({window,onSwipeLeft:()=>{w()},onSwipeRight:()=>{b()},onTapLeft:()=>{b()},
onTapRight:()=>{w()}},epubLayout==="SR2_REFLOWABLE"?{onImageTap:t=>{Android.
onImageTapped(t)}}:{})),E=!1;function F(){if(!E)try{E=!0,console.log("on\
ViewportWidthChanged");let t=document.scrollingElement;if(t===null)throw Error(
"Document scrolling element is null!");let e=t.scrollWidth,n=Android.onGetViewportWidth(),
i=n/window.devicePixelRatio;document.documentElement.style.setProperty("\
--RS__viewportWidth",`calc(${n.toString()}px / ${window.devicePixelRatio.
toString()})`),d.recompute(e,i)}finally{E=!1}}function G(t){C(t),requestAnimationFrame(
F)}function K(t,e){x(t,e)}function V(t){let e=document.getElementById(t);
if(!e){console.warn(`No element with id ${t}`);return}console.log(`Scrol\
ling to element ${e.localName} with ID ${t}`);let n=document.scrollingElement;
if(n===null){console.warn("Document scroll element is null");return}let i=e.
getBoundingClientRect(),r;D()?r=-1:r=1;let s=i.left+r*n.scrollLeft,a=n.scrollWidth,
c=n.clientWidth,l=a-c;l<0&&(l=0);let u;if(l<=0)u=0;else{let g=s/l;g<0?u=
0:g>1?u=1:u=g}f(d.findClosestPage(u),!1)}var J={highlightSearchingTerms:function(t,e){
K(t,e)},turnPageLeft:function(){b()},turnPageRight:function(){w()},goToPosition:function(t){
d.statusNow().kind==="Ready"?f(d.findClosestPage(t),!1):P=t},goToId:function(t){
V(t)},putSettings:function(t){G(t)}};window.api=J;window.addEventListener(
"error",function(t){Android.onLogError(t.message,t.filename,t.lineno)},!1);
window.addEventListener("load",function(){I().catch(e=>{console.warn(`SR\
2 math: ${String(e)}`)}),new ResizeObserver(()=>{F()}).observe(document.
documentElement),window.document.addEventListener("touchstart",e=>{T.onTouchStart(
e)}),window.document.addEventListener("touchend",e=>{T.onTouchEnd(e)}),window.
document.addEventListener("mousedown",e=>{T.onMouseDown(e)}),window.document.
addEventListener("mouseup",e=>{T.onMouseUp(e)})},!1);console.log("SR2 in\
itialized.");})();
//# sourceMappingURL=sr2.js.map
