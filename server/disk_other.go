//go:build !linux && !darwin

package main

import "errors"

func mediaSpace(string) (uint64, uint64, error) {
	return 0, 0, errors.ErrUnsupported
}
