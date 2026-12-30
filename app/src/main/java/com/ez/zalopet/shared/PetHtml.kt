package com.ez.zalopet.shared

import org.json.JSONObject

/**
 * Builds the tiny transparent HTML page that hosts one mascot.
 * All six stage SVGs are inlined so switching stages never reloads the page;
 * each SVG keeps its own embedded CSS keyframe animations.
 */
object PetHtml {
    fun build(mascotId: String, svg: (stage: String) -> String?): String {
        val map = JSONObject()
        for (stage in PetProtocol.STAGES) {
            val text = svg(stage) ?: continue
            map.put(stage, text)
        }
        // Serialize first, then escape "</" as "<\/" in the JSON text. In a JS string
        // literal "\/" decodes back to "/", so the DOM receives the original SVG; the
        // backslash only exists in the HTML source so "</script>" (or any SVG end tag)
        // can never terminate the inline script. Escaping the raw SVG before JSON
        // serialization would leave a literal "\/" in the DOM and break SVG parsing.
        val script = map.toString().replace("</", "<\\/")
        val safeId = JSONObject.quote(mascotId)
        return """
<!doctype html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
html,body{margin:0;padding:0;width:100%;height:100%;background:transparent;overflow:hidden;-webkit-user-select:none;user-select:none;}
#stage{position:absolute;left:0;top:0;right:0;bottom:0;display:flex;align-items:flex-end;justify-content:center;}
#stage>svg{width:100%;height:100%;display:block;overflow:visible;}
</style></head>
<body><div id="stage"></div>
<script>
var PET_SVGS = $script;
var PET_MASCOT = $safeId;
var currentStage = '';
function setStage(name){
  if(!PET_SVGS[name]) name = 'idle';
  currentStage = name;
  var el = document.getElementById('stage');
  el.innerHTML = PET_SVGS[name] || '';
}
window.PetStage = { set: setStage, current: function(){ return currentStage; } };
setStage('idle');
</script></body></html>
""".trimIndent()
    }
}
