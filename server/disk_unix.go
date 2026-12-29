//go:build linux || darwin

package main

import "syscall"

func mediaSpace(path string) (uint64, uint64, error) {
	var stats syscall.Statfs_t
	if err := syscall.Statfs(path, &stats); err != nil {
		return 0, 0, err
	}
	return uint64(stats.Bavail) * uint64(stats.Bsize), uint64(stats.Blocks) * uint64(stats.Bsize), nil
}
