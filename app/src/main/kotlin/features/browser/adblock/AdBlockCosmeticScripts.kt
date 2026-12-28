package com.amresalehin.emregallery.browser.adblock

import com.amresalehin.emregallery.core.preferences.ShieldsFingerprintingMode

/** Cosmetic CSS hiding, scriptlet injection, fingerprinting defense, YouTube cleanup, and reader-mode scripts. */
internal object AdBlockCosmeticScripts {

    /**
     * Generates a safe JavaScript snippet that injects Brave's cosmetic ad-hiding CSS rules
     * (plus cookie consent banner hiding when enabled) for the given page URL.
     */
    fun getCosmeticHideScript(pageUrl: String): String? {
        val cfg = AdBlockStatsTracker.activeConfig
        if (!AdBlockStatsTracker.isShieldsEnabledForUrl(pageUrl) || !cfg.cosmeticFilteringEnabled || pageUrl.isBlank()) {
            return null
        }

        val cssParts = mutableListOf<String>()
        if (AdBlockStatsTracker.adBlockReady) {
            val nativeCss = runCatching {
                AdBlockNative.nativeGetCosmeticHideCss(pageUrl)
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (nativeCss != null) cssParts.add(nativeCss)
        }
        if (cfg.blockCookieConsentNotices) {
            cssParts.add(AdBlockRuleCatalog.COOKIE_CONSENT_COSMETIC_CSS)
        }
        if (cfg.blockSwitchToAppNotices) {
            cssParts.add(AdBlockRuleCatalog.SWITCH_TO_APP_COSMETIC_CSS)
        }
        if (cssParts.isEmpty()) return null

        val combinedCss = cssParts.joinToString("\n")
        val escapedCss = combinedCss
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("</style", "<\\/style", ignoreCase = true)
        return "(function(){try{" +
            "var id='emre-brave-cosmetic';" +
            "var s=document.getElementById(id);" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent='$escapedCss';" +
            "}catch(e){}})();"
    }

    fun getCosmeticScriptlet(pageUrl: String): String? {
        val cfg = AdBlockStatsTracker.activeConfig
        if (!AdBlockStatsTracker.adBlockReady || !AdBlockStatsTracker.isShieldsEnabledForUrl(pageUrl) || !cfg.cosmeticFilteringEnabled || pageUrl.isBlank()) {
            return null
        }
        return runCatching {
            AdBlockNative.nativeGetCosmeticScriptlet(pageUrl)
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * Brave Shields anti-fingerprinting + Do Not Track / Global Privacy Control script.
     */
    fun getFingerprintingProtectionScript(
        mode: ShieldsFingerprintingMode,
        sendDoNotTrack: Boolean,
        blockWebRtcLeaks: Boolean = false
    ): String? {
        if (mode == ShieldsFingerprintingMode.DISABLED && !sendDoNotTrack && !blockWebRtcLeaks) return null
        val sb = StringBuilder("(function(){try{")
        if (blockWebRtcLeaks) {
            sb.append(
                "try{Object.defineProperty(window,'RTCPeerConnection',{get:function(){return undefined;},configurable:true});" +
                "Object.defineProperty(window,'webkitRTCPeerConnection',{get:function(){return undefined;},configurable:true});}catch(e){}"
            )
        }
        if (sendDoNotTrack) {
            sb.append(
                "Object.defineProperty(navigator,'doNotTrack',{get:function(){return '1';},configurable:true});" +
                "Object.defineProperty(navigator,'globalPrivacyControl',{get:function(){return true;},configurable:true});"
            )
        }
        if (mode != ShieldsFingerprintingMode.DISABLED) {
            val strict = mode == ShieldsFingerprintingMode.STRICT
            sb.append(
                "if(window.__emreBraveFpApplied)return;window.__emreBraveFpApplied=true;" +
                "var seed=(Math.floor(Math.random()*97)+3);" +
                "try{Object.defineProperty(navigator,'hardwareConcurrency',{get:function(){return " + (if (strict) "2" else "4") + ";},configurable:true});}catch(e){}" +
                "try{Object.defineProperty(navigator,'deviceMemory',{get:function(){return " + (if (strict) "2" else "4") + ";},configurable:true});}catch(e){}" +
                "try{if(navigator.getBattery){navigator.getBattery=function(){return Promise.reject(new Error('Blocked by Emre Shields'));};}}catch(e){}" +
                "try{var origToDataURL=HTMLCanvasElement.prototype.toDataURL;" +
                "HTMLCanvasElement.prototype.toDataURL=function(){try{var ctx=this.getContext('2d');if(ctx&&this.width>0&&this.height>0){var d=ctx.getImageData(0,0,1,1);d.data[0]=(d.data[0]+(seed%3))&255;ctx.putImageData(d,0,0);}}catch(e){}return origToDataURL.apply(this,arguments);};}catch(e){}" +
                "try{var origGetParam=WebGLRenderingContext.prototype.getParameter;" +
                "WebGLRenderingContext.prototype.getParameter=function(p){if(p===37445)return 'Generic Renderer';if(p===37446)return 'Generic GPU';return origGetParam.apply(this,arguments);};}catch(e){}"
            )
            if (strict) {
                sb.append(
                    "try{Object.defineProperty(navigator,'plugins',{get:function(){return [];},configurable:true});}catch(e){}" +
                    "try{Object.defineProperty(navigator,'languages',{get:function(){return ['en-US','en'];},configurable:true});}catch(e){}"
                )
            }
        }
        sb.append("}catch(e){}})();")
        return sb.toString()
    }

    /**
     * Brave Media "Hide YouTube distractions" cosmetic script.
     */
    fun getYouTubeDistractionsScript(pageUrl: String): String? {
        val host = AdBlockStatsTracker.normalizeHost(pageUrl)
        if (!host.endsWith("youtube.com") && host != "youtu.be") return null
        val css = "ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytm-pivot-bar-item-renderer:has(.pivot-shorts)," +
            "#related,#comments,ytm-comment-section-renderer,.ytp-ce-element,.ytp-endscreen-content," +
            "ytm-promoted-sparkles-web-renderer,ytd-merch-shelf-renderer{display:none!important;}"
        val escaped = css.replace("'", "\\'")
        return "(function(){try{var id='emre-brave-yt-clean';var s=document.getElementById(id);" +
            "if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}" +
            "s.textContent='$escaped';}catch(e){}})();"
    }

    /**
     * Brave Accessibility "Force enable zoom" viewport override script.
     */
    /**
     * Brave Site Settings "Mute sites by default" script.
     */
    fun getMuteMediaScript(): String =
        "(function(){try{" +
            "var muteAll=function(){document.querySelectorAll('video,audio').forEach(function(el){el.muted=true;});};" +
            "muteAll();" +
            "if(!window.__emreBraveMuteObs){window.__emreBraveMuteObs=new MutationObserver(muteAll);" +
            "window.__emreBraveMuteObs.observe(document.documentElement,{childList:true,subtree:true});}" +
            "}catch(e){}})();"

    fun getForceZoomScript(): String =
        "(function(){try{var ms=document.querySelectorAll('meta[name=viewport],meta[name=VIEWPORT]');" +
            "var m=ms.length?ms[ms.length-1]:null;" +
            "for(var i=0;i<ms.length-1;i++){if(ms[i].parentNode)ms[i].parentNode.removeChild(ms[i]);}" +
            "if(!m){m=document.createElement('meta');m.name='viewport';(document.head||document.documentElement).appendChild(m);}" +
            "m.content='width=device-width,initial-scale=1.0,maximum-scale=5.0,user-scalable=yes';" +
            "if(document.documentElement)document.documentElement.style.touchAction='auto';" +
            "if(document.body)document.body.style.touchAction='auto';" +
            "}catch(e){}})();"

    /**
     * Brave Accessibility "Simplified view / Reader mode" toggle script.
     */
    fun getReaderModeScript(): String =
        "(function(){try{" +
            "var existing=document.getElementById('emre-brave-reader');" +
            "if(existing){existing.remove();document.body.style.overflow='';return;}" +
            "var title=document.title||'Article';" +
            "var root=document.querySelector('article,main,[role=main],.post-content,.article-content')||document.body;" +
            "var paras=Array.from(root.querySelectorAll('h1,h2,h3,p,li,blockquote')).map(function(el){" +
            "var t=(el.innerText||'').trim();if(t.length<18&&el.tagName==='P')return '';" +
            "var tag=el.tagName.toLowerCase();return '<'+tag+'>'+t.replace(/</g,'&lt;').replace(/>/g,'&gt;')+'</'+tag+'>';" +
            "}).filter(Boolean).join('');" +
            "if(!paras){paras='<p>'+(document.body.innerText||'').slice(0,12000).replace(/</g,'&lt;')+'</p>';}" +
            "var dark=window.matchMedia&&window.matchMedia('(prefers-color-scheme: dark)').matches;" +
            "var bg=dark?'#101010':'#FFFFFF';var fg=dark?'#F0F0F0':'#101010';" +
            "var ov=document.createElement('div');ov.id='emre-brave-reader';" +
            "ov.style.cssText='position:fixed;inset:0;z-index:2147483647;overflow-y:auto;background:'+bg+';color:'+fg+';padding:24px 20px 64px;font-family:Georgia,serif;line-height:1.7;font-size:18px;';" +
            "ov.innerHTML='<div style=\"max-width:680px;margin:0 auto;\">'+" +
            "'<div style=\"display:flex;justify-content:space-between;align-items:center;margin-bottom:20px;font-family:sans-serif;\">'+" +
            "'<span style=\"font-size:12px;opacity:0.7;letter-spacing:0.08em;text-transform:uppercase;\">Simplified View</span>'+" +
            "'<button id=\"emre-reader-close\" style=\"border:1px solid currentColor;background:transparent;color:inherit;padding:6px 14px;border-radius:999px;font-size:13px;\">Exit</button></div>'+" +
            "'<h1 style=\"font-size:26px;line-height:1.3;margin-bottom:18px;\">'+title.replace(/</g,'&lt;')+'</h1>'+paras+'</div>';" +
            "document.body.appendChild(ov);document.body.style.overflow='hidden';" +
            "document.getElementById('emre-reader-close').onclick=function(){ov.remove();document.body.style.overflow='';};" +
            "}catch(e){}})();"
}
