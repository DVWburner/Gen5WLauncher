export const workspaceKey = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/
export type Pack = { key: string; layout: Theme; assets: string[]; revision: string }

export type Theme = {
  formatVersion: number
  id: string
  name: string
  author: string
  version: string
  revision: number
  category: string
  minAppVersion?: string
  compatibleVersions?: string[]
  createdAt?: string
  updatedAt?: string
  description?: string
  referenceWidth: number
  referenceHeight: number
  tokens: ThemeTokens
  background: BackgroundSpec
  root: LayoutNode
  pages?: LayoutNode[]
}

export type ThemeTokens = {
  showSystemBar: boolean
  soundMode: string
  speedUnit: string
  tempUnit: string
  cornerRadiusPx: number
  accentColor: string
  okColor: string
  warnColor: string
  dangerColor: string
}

export type BackgroundSpec = {
  type: string
  primaryColor: string
  secondaryColor: string
  accentColor: string
  secondaryAccentColor: string
  dimColor?: string
  bitmapAsset?: string
  framesDir?: string
  gifAsset?: string
  videoAsset?: string
  fps?: number
  speed?: number
}

export type LayoutNode = {
  id: string
  type?: string
  kind?: string
  layout?: string
  pageTitle?: string
  swipeEnabled?: boolean
  visibleWhen?: string
  hideMode?: string
  showDots?: boolean
  columns?: number
  rows?: number
  gapPx?: number
  paddingPx?: number[]
  bounds?: number[]
  width?: number
  height?: number
  flexWeight?: number
  colSpan?: number
  rowSpan?: number
  title?: string
  subtitle?: string
  icon?: string
  animIcon?: string
  badgeText?: string
  telemetryKey?: string
  unit?: string
  minValue?: number
  maxValue?: number
  orientation?: string
  showText?: boolean
  wrapText?: boolean
  maxLines?: number
  scaleType?: string
  bitmapAsset?: string
  marginPx?: number[]
  horizontalAlign?: string
  verticalAlign?: string
  style?: WidgetStyle
  indicator?: IndicatorStyle
  animation?: AnimationSpec
  action?: ActionSpec
  children?: LayoutNode[]
}

export type WidgetStyle = {
  transparent?: boolean
  bgColor?: string
  bgEndColor?: string
  gradientAngle?: number
  pressedColor?: string
  borderColor?: string
  accentColor?: string
  textColor?: string
  subTextColor?: string
  iconTint?: string
  borderWidthPx?: number
  cornerRadiusPx?: number
  iconSizePx?: number
  titleSizePx?: number
  subtitleSizePx?: number
  textAlign?: string
  verticalAlign?: string
  fontFamily?: string
  fontWeight?: string
  fontItalic?: boolean
  opacity?: number
  bgBitmapAsset?: string
  bgAnimAsset?: string
  bgAnimFps?: number
  bgDimAlpha?: number
  paddingPx?: number[]
}

export type IndicatorStyle = {
  mode?: string
  align?: string
  activeFillColor?: string
  inactiveFillColor?: string
  activeBorderColor?: string
  inactiveBorderColor?: string
  activeTextColor?: string
  inactiveTextColor?: string
  fontFamily?: string
  fontWeight?: string
  fontItalic?: boolean
  textSizePx?: number
  cornerRadiusPx?: number
  borderWidthPx?: number
  gapPx?: number
  padXPx?: number
  padYPx?: number
  dotWidthPx?: number
  dotHeightPx?: number
  activeDotWidthPx?: number
}

export type AnimationSpec = {
  pressScale?: number
  enterDelayMs?: number
  enterDurationMs?: number
  idleEffect?: string
  idleSpeed?: number
  idleIntensity?: number
}

export type ActionSpec = {
  type: string
  package?: string
  class?: string
  intentAction?: string
  extraKey?: string
  extraType?: string
  extraVal?: string
  extraIntKey?: string
  extraIntValue?: number
  fallbackPackage?: string
  fallbackClass?: string
  cmd?: string
}
