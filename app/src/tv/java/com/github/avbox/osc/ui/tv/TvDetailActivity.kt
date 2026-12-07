package com.github.avbox.osc.ui.tv

import com.github.avbox.osc.ui.DetailActivity

/**
 * TV detail page.
 *
 * The stock detail screen already renders what a viewer needs on a big screen - backdrop, title,
 * meta, play buttons, one row of play lines and the episode grid - and it is driven by the real
 * site data. Re-skinning it in a hand-rolled layout only produced empty shells, so the TV build
 * simply uses it as-is.
 */
class TvDetailActivity : DetailActivity()
