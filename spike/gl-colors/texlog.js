// Copyright (C) 2026 Mike Dillmann (DivCurl)
// GNU General Public License v3 or later; see LICENSE.
// Counts the texture uploads the game makes through WebGL by internal format, format and type
// (window.TEXLOG), to see whether GL4ES turns any into 16-bit textures (RGB565, RGBA4444, RGBA5551).
(() => {
  window.TEXLOG = {};
  for (const C of [WebGLRenderingContext, window.WebGL2RenderingContext].filter(Boolean)) {
    const orig = C.prototype.texImage2D;
    C.prototype.texImage2D = function (...a) {
      const key = a.length >= 9 ? a[2] + '/' + a[6] + '/' + a[7] : 'other';
      window.TEXLOG[key] = (window.TEXLOG[key] || 0) + 1;
      return orig.apply(this, a);
    };
  }
})();
