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
	ole32              = syscall.NewLazyDLL("ole32.dll")
	coCreateInstance   = ole32.NewProc("CoCreateInstance")
)

type comGUID struct {
	Data1 uint32
	Data2 uint16
	Data3 uint16
	Data4 [8]byte
}

var (
	clsidTaskbarList = comGUID{0x56FDF344, 0xFD6D, 0x11d0, [8]byte{0x95, 0x8A, 0x00, 0x60, 0x97, 0xC9, 0xA0, 0x90}}
	iidITaskbarList3 = comGUID{0xEA1AFB91, 0x9E28, 0x4B86, [8]byte{0x90, 0xE9, 0x9E, 0x9F, 0x8A, 0x5E, 0xEF, 0xAF}}
)

type taskbarList3 struct {
	ptr uintptr
}

func newTaskbarList3() *taskbarList3 {
	const clsctxInprocServer = 0x1
	var ptr uintptr
	hr, _, _ := coCreateInstance.Call(
		uintptr(unsafe.Pointer(&clsidTaskbarList)),
		0,
		clsctxInprocServer,
		uintptr(unsafe.Pointer(&iidITaskbarList3)),
		uintptr(unsafe.Pointer(&ptr)),
	)
	if int32(hr) < 0 || ptr == 0 {
		return nil
	}
	t := &taskbarList3{ptr: ptr}
	// ITaskbarList::HrInit is vtable slot 3
	vtbl := *(*[20]uintptr)(unsafe.Pointer(*(*uintptr)(unsafe.Pointer(ptr))))
	hrInit, _, _ := syscall.SyscallN(vtbl[3], ptr)
	if int32(hrInit) < 0 {
		t.release()
		return nil
	}
	return t
}

func (t *taskbarList3) setOverlayIcon(hwnd, hIcon uintptr, desc string) bool {
	if t == nil || t.ptr == 0 || hwnd == 0 {
		return false
	}
	var descPtr *uint16
	if desc != "" {
		descPtr, _ = syscall.UTF16PtrFromString(desc)
	}
	// ITaskbarList3::SetOverlayIcon is vtable slot 18
	vtbl := *(*[20]uintptr)(unsafe.Pointer(*(*uintptr)(unsafe.Pointer(t.ptr))))
	hr, _, _ := syscall.SyscallN(vtbl[18], t.ptr, hwnd, hIcon, uintptr(unsafe.Pointer(descPtr)))
	return int32(hr) >= 0
}

func (t *taskbarList3) release() {
	if t == nil || t.ptr == 0 {
		return
	}
	// IUnknown::Release is vtable slot 2
	vtbl := *(*[4]uintptr)(unsafe.Pointer(*(*uintptr)(unsafe.Pointer(t.ptr))))
	_, _, _ = syscall.SyscallN(vtbl[2], t.ptr)
	t.ptr = 0
}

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
	big     uintptr
	small   uintptr
	overlay uintptr
}

type statusIconSet struct {
	icons map[string]iconPair
}

func loadStatusIconSet(style string) *statusIconSet {
	assetPath := "ui/icon-256.png"
	switch style {
	case "light":
		assetPath = "ui/icon-light-256.png"
	case "blue":
		assetPath = "ui/icon-blue-256.png"
	case "metal":
		assetPath = "ui/icon-metal-256.png"
	}
	raw, err := embedded.ReadFile(assetPath)
	if err != nil {
		raw, err = embedded.ReadFile("ui/icon-256.png")
		if err != nil {
			return nil
		}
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
		var overlayIcon uintptr
		if badgeCol != nil {
			drawStatusBadge(bigImg, *badgeCol)
			drawStatusBadge(smallImg, *badgeCol)
			overlayIcon = nrgbaToHICON(makeOverlayBadgeImage(16, *badgeCol))
		}
		set.icons[key] = iconPair{
			big:     nrgbaToHICON(bigImg),
			small:   nrgbaToHICON(smallImg),
			overlay: overlayIcon,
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
		if pair.overlay != 0 {
			destroyIconProc.Call(pair.overlay)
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

// makeOverlayBadgeImage creates a standalone 16x16 circular status badge with a crisp white outline
// for Windows Taskbar ITaskbarList3::SetOverlayIcon.
func makeOverlayBadgeImage(size int, fill color.NRGBA) *image.NRGBA {
	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	cx, cy := float64(size)*0.5, float64(size)*0.5
	outerR := float64(size) * 0.29
	innerR := float64(size) * 0.21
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

	for y := 0; y < size; y++ {
		for x := 0; x < size; x++ {
			d := math.Hypot(float64(x)+0.5-cx, float64(y)+0.5-cy)
			if d <= outerR+0.8 {
				blend(x, y, white, outerR+0.5-d)
			}
			if d <= innerR+0.8 {
				blend(x, y, fill, innerR+0.5-d)
			}
		}
	}
	return img
}

// drawStatusBadge draws a crisp circular status dot with white outline in the top-right corner.
func drawStatusBadge(img *image.NRGBA, fill color.NRGBA) {
	b := img.Bounds()
	w, h := float64(b.Dx()), float64(b.Dy())
	cx, cy := w*0.80, h*0.20
	outerR := w * 0.165
	innerR := w * 0.115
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
