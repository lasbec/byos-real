package main

import (
	"bytes"
	"errors"
	"image"
	"image/jpeg"
	"mime/multipart"
	"net/textproto"
	"testing"
	"time"
)

func testJPEG(t *testing.T) []byte {
	t.Helper()
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, image.NewRGBA(image.Rect(0, 0, 10, 10)), nil); err != nil {
		t.Fatal(err)
	}
	return buf.Bytes()
}

func TestUploadValidation(t *testing.T) {
	raw := testJPEG(t)
	tagged := append([]byte{255, 216, 255, 225, 0, 6, 'E', 'x', 'i', 'f'}, raw[2:]...)
	clean, err := sanitize(tagged)
	if err != nil || bytes.Contains(clean, []byte("Exif")) {
		t.Fatalf("metadata remained or decode failed: %v", err)
	}
	large := bytes.Clone(raw)
	i := bytes.Index(large, []byte{255, 192})
	copy(large[i+5:], []byte{0x10, 0, 0x10, 0})
	for _, tc := range []struct {
		data []byte
		want status
	}{
		{raw[:len(raw)-3], 400}, {[]byte("not a photo"), 400}, {make([]byte, maxPhoto+1), 413}, {large, 413},
	} {
		if _, err := sanitize(tc.data); !errors.Is(err, tc.want) {
			t.Errorf("want %v, got %v", tc.want, err)
		}
	}
	for _, names := range [][]string{{"front"}, {"rear", "rear"}, {"front", "rear", "other"}} {
		data, kind := multipartPhotos(t, names...)
		if _, err := parsePhotos(multipart.NewReader(data, kind), nil, "front", "rear"); !errors.Is(err, status(400)) {
			t.Errorf("accepted %v", names)
		}
	}
}

func multipartPhotos(t *testing.T, names ...string) (*bytes.Buffer, string) {
	t.Helper()
	buf := new(bytes.Buffer)
	writer := multipart.NewWriter(buf)
	for _, name := range names {
		part, err := writer.CreatePart(textproto.MIMEHeader{"Content-Disposition": {`form-data; name="` + name + `"`}, "Content-Type": {"image/jpeg"}})
		if err != nil {
			t.Fatal(err)
		}
		if _, err = part.Write(testJPEG(t)); err != nil {
			t.Fatal(err)
		}
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return buf, writer.Boundary()
}

func TestGracePeriod(t *testing.T) {
	p := Prompt{Start: 5, Deadline: 125}
	if p.late(time.Unix(130, 0)) || !p.late(time.Unix(130, 1)) {
		t.Fatal("incorrect grace boundary")
	}
}

func TestInterruptedMultipartUpload(t *testing.T) {
	body, boundary := multipartPhotos(t, "front", "rear")
	withoutNewline := bytes.NewReader(body.Bytes()[:body.Len()-2])
	if _, err := parsePhotos(multipart.NewReader(withoutNewline, boundary), nil, "front", "rear"); err != nil {
		t.Fatal(err)
	}
	for _, missing := range []int{3, 4, 5} {
		truncated := bytes.NewReader(body.Bytes()[:body.Len()-missing])
		if _, err := parsePhotos(multipart.NewReader(truncated, boundary), nil, "front", "rear"); !errors.Is(err, status(400)) {
			t.Errorf("missing %d bytes: got %v, want invalid request", missing, err)
		}
	}
}
