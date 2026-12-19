//go:build windows

package main

import (
	"bytes"
	"image"
	"image/color"
	"image/png"
	"math"
	"syscall"
	"unsafe"
)

var (
	gdi32              = syscall.NewLazyDLL("gdi32.dll")
	createDIBSection   = gdi32.NewProc("CreateDIBSection")
	createBitmapProc   = gdi32.NewProc("CreateBitmap")
	deleteObjectProc   = gdi32.NewProc("DeleteObject")
	createIconIndirect = user32.NewProc("CreateIconIndirect")
)

type bitmapInfoHeader struct {
	BiSize          uint32
	BiWidth         int32
	BiHeight        int32
	BiPlanes        uint16
	BiBitCount      uint16
	BiCompression   uint32
	BiSizeImage     uint32
	BiXPelsPerMeter int32
	BiYPelsPerMeter int32
	BiClrUsed       uint32
	BiClrImportant  uint32
}

type bitmapInfo struct {
	BmiHeader bitmapInfoHeader
	BmiColors [1]uint32
}

type iconInfo struct {
	FIcon    int32
	XHotspot uint32
	YHotspot uint32
	HbmMask  uintptr
	HbmColor uintptr
}

type iconPair struct {
	big   uintptr
	small uintptr
}

type statusIconSet struct {
	icons map[string]iconPair
}

func loadStatusIconSet() *statusIconSet {
	raw, err := embedded.ReadFile("ui/icon-256.png")
	if err != nil {
		return nil
	}
	src, err := png.Decode(bytes.NewReader(raw))
	if err != nil {
		return nil
	}

	states := map[string]*color.NRGBA{
		"disconnected": nil,
		"connecting":   {R: 0xF5, G: 0x9E, B: 0x0B, A: 0xFF}, // yellow
		"connected":    {R: 0x22, G: 0xC5, B: 0x5E, A: 0xFF}, // green
		"error":        {R: 0xEF, G: 0x44, B: 0x44, A: 0xFF}, // red
	}

	set := &statusIconSet{icons: make(map[string]iconPair, len(states))}
	for key, badgeCol := range states {
		bigImg := scaleImageBilinear(src, 32, 32)
		smallImg := scaleImageBilinear(src, 16, 16)
		if badgeCol != nil {
			drawStatusBadge(bigImg, *badgeCol)
			drawStatusBadge(smallImg, *badgeCol)
		}
		set.icons[key] = iconPair{
			big:   nrgbaToHICON(bigImg),
			small: nrgbaToHICON(smallImg),
		}
	}
	return set
}

func (s *statusIconSet) destroy() {
	if s == nil {
		return
	}
	for _, pair := range s.icons {
		if pair.big != 0 {
			destroyIconProc.Call(pair.big)
		}
		if pair.small != 0 {
			destroyIconProc.Call(pair.small)
		}
	}
	s.icons = nil
}

func (s *statusIconSet) get(status string) (iconPair, bool) {
	if s == nil {
		return iconPair{}, false
	}
	p, ok := s.icons[status]
	if !ok {
		p, ok = s.icons["disconnected"]
	}
	return p, ok
}

func scaleImageBilinear(src image.Image, dstW, dstH int) *image.NRGBA {
	sb := src.Bounds()
	sw, sh := sb.Dx(), sb.Dy()
	dst := image.NewNRGBA(image.Rect(0, 0, dstW, dstH))
	if sw <= 0 || sh <= 0 {
		return dst
	}
	for y := 0; y < dstH; y++ {
		sy := (float64(y)+0.5)*float64(sh)/float64(dstH) - 0.5
		if sy < 0 {
			sy = 0
		}
		y0 := int(sy)
		y1 := y0 + 1
		if y1 >= sh {
			y1 = sh - 1
		}
		fy := sy - float64(y0)
		for x := 0; x < dstW; x++ {
			sx := (float64(x)+0.5)*float64(sw)/float64(dstW) - 0.5
			if sx < 0 {
				sx = 0
			}
			x0 := int(sx)
			x1 := x0 + 1
			if x1 >= sw {
				x1 = sw - 1
			}
			fx := sx - float64(x0)

			c00 := color.NRGBAModel.Convert(src.At(sb.Min.X+x0, sb.Min.Y+y0)).(color.NRGBA)
			c10 := color.NRGBAModel.Convert(src.At(sb.Min.X+x1, sb.Min.Y+y0)).(color.NRGBA)
			c01 := color.NRGBAModel.Convert(src.At(sb.Min.X+x0, sb.Min.Y+y1)).(color.NRGBA)
			c11 := color.NRGBAModel.Convert(src.At(sb.Min.X+x1, sb.Min.Y+y1)).(color.NRGBA)

			lerp := func(a, b uint8, t float64) float64 { return float64(a)*(1-t) + float64(b)*t }
			ch := func(v00, v10, v01, v11 uint8) uint8 {
				top := lerp(v00, v10, fx)
				bot := lerp(v01, v11, fx)
				return uint8(math.Round(top*(1-fy) + bot*fy))
			}
			dst.SetNRGBA(x, y, color.NRGBA{
				R: ch(c00.R, c10.R, c01.R, c11.R),
				G: ch(c00.G, c10.G, c01.G, c11.G),
				B: ch(c00.B, c10.B, c01.B, c11.B),
				A: ch(c00.A, c10.A, c01.A, c11.A),
			})
		}
	}
	return dst
}

// drawStatusBadge draws a crisp circular status dot with white outline in the top-right corner.
func drawStatusBadge(img *image.NRGBA, fill color.NRGBA) {
	b := img.Bounds()
	w, h := float64(b.Dx()), float64(b.Dy())
	cx, cy := w*0.76, h*0.24
	outerR := w * 0.24
	innerR := w * 0.165
	white := color.NRGBA{R: 255, G: 255, B: 255, A: 255}

	blend := func(x, y int, src color.NRGBA, cov float64) {
		if cov <= 0 {
			return
		}
		if cov > 1 {
			cov = 1
		}
		sa := (float64(src.A) / 255.0) * cov
		dst := img.NRGBAAt(x, y)
		da := float64(dst.A) / 255.0
		oa := sa + da*(1-sa)
		if oa <= 0 {
			return
		}
		r := (float64(src.R)*sa + float64(dst.R)*da*(1-sa)) / oa
		g := (float64(src.G)*sa + float64(dst.G)*da*(1-sa)) / oa
		bl := (float64(src.B)*sa + float64(dst.B)*da*(1-sa)) / oa
		img.SetNRGBA(x, y, color.NRGBA{
			R: uint8(math.Round(r)),
			G: uint8(math.Round(g)),
			B: uint8(math.Round(bl)),
			A: uint8(math.Round(oa * 255)),
		})
	}

	for y := 0; y < b.Dy(); y++ {
		for x := 0; x < b.Dx(); x++ {
			d := math.Hypot(float64(x)+0.5-cx, float64(y)+0.5-cy)
			if d <= outerR+0.8 {
				blend(x, y, white, outerR+0.5-d)
			}
			if d <= innerR+0.8 {
				blend(x, y, fill, innerR+0.5-d)
			}
		}
	}
}

func nrgbaToHICON(img *image.NRGBA) uintptr {
	b := img.Bounds()
	w, h := b.Dx(), b.Dy()
	var bi bitmapInfo
	bi.BmiHeader.BiSize = uint32(unsafe.Sizeof(bi.BmiHeader))
	bi.BmiHeader.BiWidth = int32(w)
	bi.BmiHeader.BiHeight = int32(-h) // top-down DIB
	bi.BmiHeader.BiPlanes = 1
	bi.BmiHeader.BiBitCount = 32

	var bits unsafe.Pointer
	hColor, _, _ := createDIBSection.Call(0, uintptr(unsafe.Pointer(&bi)), 0, uintptr(unsafe.Pointer(&bits)), 0, 0)
	if hColor == 0 || bits == nil {
		return 0
	}
	defer deleteObjectProc.Call(hColor)

	px := unsafe.Slice((*byte)(bits), w*h*4)
	for y := 0; y < h; y++ {
		for x := 0; x < w; x++ {
			c := img.NRGBAAt(x, y)
			// BGRA premultiplied alpha
			a := uint32(c.A)
			idx := (y*w + x) * 4
			px[idx+0] = byte((uint32(c.B) * a) / 255)
			px[idx+1] = byte((uint32(c.G) * a) / 255)
			px[idx+2] = byte((uint32(c.R) * a) / 255)
			px[idx+3] = byte(a)
		}
	}

	maskStride := ((w + 15) / 16) * 2
	mask := make([]byte, maskStride*h)
	hMask, _, _ := createBitmapProc.Call(uintptr(w), uintptr(h), 1, 1, uintptr(unsafe.Pointer(&mask[0])))
	if hMask == 0 {
		return 0
	}
	defer deleteObjectProc.Call(hMask)

	ii := iconInfo{
		FIcon:    1,
		HbmMask:  hMask,
		HbmColor: hColor,
	}
	hIcon, _, _ := createIconIndirect.Call(uintptr(unsafe.Pointer(&ii)))
	return hIcon
}
