package com.lightjet.t3code

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import kotlinx.serialization.json.JsonPrimitive
import java.awt.Color

internal fun t3PageStyleScript(): String {
  val scheme = EditorColorsManager.getInstance().globalScheme
  val background = scheme.defaultBackground.toCssColor()
  val foreground = scheme.defaultForeground.toCssColor()
  val panel = UIUtil.getPanelBackground().toCssColor()
  val input = UIUtil.getTextFieldBackground()?.toCssColor() ?: panel
  val inactiveText = NamedColorUtil.getInactiveTextColor().toCssColor()
  val border = JBColor.border().toCssColor()
  val hover = JBUI.CurrentTheme.List.Hover.background(true).toCssColor()
  val selection = JBUI.CurrentTheme.List.Selection.background(true).toCssColor()
  val focus = JBUI.CurrentTheme.Focus.focusColor().toCssColor()

  val css = """
    :root, :root[data-chat-width] {
      --chat-content-max-width: 100% !important;
    }
    :root {
      --app-theme-canvas: $background !important;
      --app-theme-chrome: $background !important;
      --app-theme-toolbar: $background !important;
      --app-theme-sidebar: $background !important;
      --app-theme-surface: $background !important;
      --app-theme-code-background: $background !important;
      --app-theme-terminal-background: $background !important;
      --background: $background !important;
      --card: $background !important;
      --sidebar: $background !important;

      --app-theme-text: $foreground !important;
      --app-theme-message-foreground: $foreground !important;
      --app-theme-toolbar-foreground: $foreground !important;
      --app-theme-sidebar-foreground: $foreground !important;
      --app-theme-code-foreground: $foreground !important;
      --app-theme-terminal-foreground: $foreground !important;
      --app-theme-secondary-foreground: $foreground !important;
      --app-theme-accent-surface-foreground: $foreground !important;
      --app-theme-toolbar-control-foreground: $foreground !important;
      --foreground: $foreground !important;

      --app-theme-surface-raised: $panel !important;
      --app-theme-surface-overlay: $panel !important;
      --app-theme-message-surface: $panel !important;
      --app-theme-secondary: $panel !important;
      --app-theme-muted: $panel !important;
      --app-theme-toolbar-control: $panel !important;
      --app-theme-sidebar-control-surface: $panel !important;
      --app-theme-accent-surface: $panel !important;
      --popover: $panel !important;
      --muted: $panel !important;

      --app-theme-input: $input !important;
      --input: $input !important;

      --app-theme-muted-foreground: $inactiveText !important;
      --app-theme-placeholder: $inactiveText !important;
      --app-theme-secondary-label: $inactiveText !important;
      --app-theme-icon-muted: $inactiveText !important;
      --app-theme-sidebar-muted-foreground: $inactiveText !important;

      --app-theme-border: $border !important;
      --app-theme-toolbar-border: $border !important;
      --app-theme-sidebar-border: $border !important;
      --border: $border !important;

      --app-theme-sidebar-row-hover: $hover !important;
      --app-theme-toolbar-control-hover: $hover !important;
      --app-theme-message-action-hover: $hover !important;
      --app-theme-sidebar-row-selected: $selection !important;
      --app-theme-sidebar-row-active: $selection !important;
      --app-theme-focus: $focus !important;
    }
    html, body {
      background: $background !important;
    }
    /* The IDE shows the project and thread already, so the header row only keeps the panel buttons, floating top-right. */
    [data-chat-column] {
      position: relative !important;
      /* The chat spans the whole tab, so keep a fixed gutter on both sides instead of touching the tab edges. */
      padding-left: 24px !important;
      padding-right: 24px !important;
      box-sizing: border-box !important;
    }
    [data-chat-header] {
      position: absolute !important;
      top: 6px !important;
      right: 8px !important;
      left: auto !important;
      width: auto !important;
      height: auto !important;
      min-height: 0 !important;
      padding: 0 !important;
      background: transparent !important;
      border: none !important;
      z-index: 30 !important;
      pointer-events: none !important;
    }
    [data-chat-header] *:not([data-panel-layout-controls], [data-panel-layout-controls] *, :has([data-panel-layout-controls])) {
      display: none !important;
    }
    /* The floating main-sidebar toggle shown while T3's sidebar is collapsed. LightJet's tool window replaces that sidebar. */
    [data-sidebar-control], [data-slot="sidebar-trigger"] {
      display: none !important;
    }
    [data-chat-header] [data-panel-layout-controls] {
      pointer-events: auto !important;
      height: auto !important;
      padding: 2px !important;
      border: 1px solid $border !important;
      border-radius: 8px !important;
      background: $panel !important;
    }
  """.trimIndent()

  return """
    (() => {
      let style = document.getElementById('lightjet-page-style');
      if (!style) {
        style = document.createElement('style');
        style.id = 'lightjet-page-style';
        document.head.appendChild(style);
      }
      style.textContent = ${JsonPrimitive(css).toString()};
    })();
  """.trimIndent()
}

internal fun Color.toCssColor(): String =
  if (alpha == 255) ColorUtil.toHtmlColor(this) else "rgba($red, $green, $blue, ${alpha / 255.0})"
