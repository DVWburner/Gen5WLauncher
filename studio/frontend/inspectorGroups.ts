import {
  Component,
  Eye,
  FileImage,
  GalleryHorizontal,
  Gauge,
  Grid2X2,
  Image,
  LayoutPanelTop,
  MousePointerClick,
  Move,
  Palette,
  Play,
  SquarePadding,
  SwatchBook,
  Type,
  Wallpaper,
  type LucideIcon,
} from 'lucide-react'
import type { LayoutNode, Theme } from '../shared/model.ts'

type Sources = {
  layer: LayoutNode
  theme: Theme
} & Pick<Theme, 'background' | 'tokens'> &
  Required<Pick<LayoutNode, 'style' | 'action' | 'animation' | 'indicator'>>
export type Section = keyof Sources
type Group = {
  [S in Section]: {
    source: S
    title: string
    icon: LucideIcon
    open?: boolean
    rows: (keyof Sources[S] | [keyof Sources[S], keyof Sources[S]])[]
  }
}[Section]

export const themeGroups: Group[] = [
  {
    source: 'theme',
    title: 'Theme details',
    icon: LayoutPanelTop,
    open: true,
    rows: [
      'name',
      'id',
      'author',
      'category',
      'description',
      ['version', 'revision'],
      'minAppVersion',
      'compatibleVersions',
      ['referenceWidth', 'referenceHeight'],
    ],
  },
  {
    source: 'background',
    title: 'Background',
    icon: Wallpaper,
    rows: [
      'type',
      'primaryColor',
      'secondaryColor',
      'accentColor',
      'secondaryAccentColor',
      'dimColor',
      'bitmapAsset',
      'framesDir',
      'gifAsset',
      'videoAsset',
      ['fps', 'speed'],
    ],
  },
  {
    source: 'tokens',
    title: 'Tokens',
    icon: SwatchBook,
    rows: [
      ['speedUnit', 'tempUnit'],
      'soundMode',
      'showSystemBar',
      'cornerRadiusPx',
      'accentColor',
      'okColor',
      'warnColor',
      'dangerColor',
    ],
  },
]

function layerGroups(panel: boolean): Group[] {
  return [
    panel
      ? {
          source: 'layer',
          title: 'Panel',
          icon: LayoutPanelTop,
          open: true,
          rows: ['id', 'layout', 'pageTitle'],
        }
      : {
          source: 'layer',
          title: 'Widget',
          icon: Component,
          open: true,
          rows: ['id', 'kind', 'title', 'subtitle'],
        },
    {
      source: 'layer',
      title: 'Position & size',
      icon: Move,
      open: true,
      rows: [['horizontalAlign', 'verticalAlign'], 'bounds', ['width', 'height']],
    },
    { source: 'layer', title: 'Spacing', icon: SquarePadding, rows: ['marginPx', 'paddingPx'] },
    {
      source: 'layer',
      title: 'Grid & flex',
      icon: Grid2X2,
      rows: panel
        ? [['columns', 'rows'], 'gapPx', ['colSpan', 'rowSpan'], 'flexWeight']
        : [['colSpan', 'rowSpan'], 'flexWeight'],
    },
    {
      source: 'style',
      title: 'Appearance',
      icon: Palette,
      rows: [
        ['opacity', 'transparent'],
        'bgColor',
        'bgEndColor',
        'gradientAngle',
        'accentColor',
        'pressedColor',
        'borderColor',
        ['borderWidthPx', 'cornerRadiusPx'],
        'paddingPx',
      ],
    },
    {
      source: 'style',
      title: 'Typography',
      icon: Type,
      rows: [
        'fontFamily',
        ['fontWeight', 'fontItalic'],
        ['titleSizePx', 'subtitleSizePx'],
        ['textAlign', 'verticalAlign'],
        'textColor',
        'subTextColor',
      ],
    },
    {
      source: 'style',
      title: 'Icon & background',
      icon: Image,
      rows: ['iconTint', 'iconSizePx', 'bgBitmapAsset', 'bgAnimAsset', ['bgAnimFps', 'bgDimAlpha']],
    },
    ...(panel ? panelGroups : widgetGroups),
    { source: 'layer', title: 'Visibility', icon: Eye, rows: ['visibleWhen', 'hideMode'] },
    {
      source: 'action',
      title: 'Action',
      icon: MousePointerClick,
      rows: [
        'type',
        'cmd',
        'package',
        'class',
        'intentAction',
        'extraKey',
        'extraType',
        'extraVal',
        'extraIntKey',
        'extraIntValue',
        'fallbackPackage',
        'fallbackClass',
      ],
    },
    {
      source: 'animation',
      title: 'Animation',
      icon: Play,
      rows: ['pressScale', ['enterDelayMs', 'enterDurationMs'], 'idleEffect', ['idleSpeed', 'idleIntensity']],
    },
    {
      source: 'indicator',
      title: 'Page indicator',
      icon: GalleryHorizontal,
      rows: [
        ['mode', 'align'],
        'activeFillColor',
        'inactiveFillColor',
        'activeBorderColor',
        'inactiveBorderColor',
        'activeTextColor',
        'inactiveTextColor',
        'fontFamily',
        ['fontWeight', 'fontItalic'],
        'textSizePx',
        ['cornerRadiusPx', 'borderWidthPx'],
        'gapPx',
        ['padXPx', 'padYPx'],
        ['dotWidthPx', 'dotHeightPx'],
        'activeDotWidthPx',
      ],
    },
  ]
}

const panelGroups: Group[] = [
  { source: 'layer', title: 'Paging', icon: GalleryHorizontal, rows: [['swipeEnabled', 'showDots']] },
]
const widgetGroups: Group[] = [
  {
    source: 'layer',
    title: 'Content',
    icon: FileImage,
    rows: ['badgeText', 'icon', 'animIcon', 'bitmapAsset', 'scaleType', ['showText', 'wrapText'], 'maxLines'],
  },
  {
    source: 'layer',
    title: 'Telemetry',
    icon: Gauge,
    rows: ['telemetryKey', ['minValue', 'maxValue'], 'unit', 'orientation'],
  },
]

export const panelProperties = layerGroups(true)
export const widgetProperties = layerGroups(false)
