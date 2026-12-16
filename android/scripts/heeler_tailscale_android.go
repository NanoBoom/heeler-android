// Copyright (c) Heeler contributors
// SPDX-License-Identifier: BSD-3-Clause

//go:build android

// Heeler's Android additions to libtailscale's package main, copied into the
// pinned libtailscale tree by android/scripts/build-overlay-native.sh (the
// iOS build has no such file).
//
// The environment: Go copies the one the process started with (bionic hands
// a dlopen'ed library's constructors the initial envp), but the app sets
// XDG_CACHE_HOME, TMPDIR and the rest later, before it loads this library
// (android/BRIDGE.md, "Start"). Without them tsnet finds no directory for
// its log state and panics. init copies the current environment into Go's.
//
// Network interfaces: Android denies an app's UID the netlink socket that
// Go's net.Interfaces binds, so tsnet's network monitor cannot start inside
// the app ("route ip+net: netlinkrib: permission denied"; a process under
// adb shell is allowed). Tailscale's own Android app registers a Java-backed interface
// getter; tailscale.com/feature/androidbin covers raw binaries but is not
// registered in cgo builds. This registers a getter over bionic's
// getifaddrs(3), which works in the app sandbox: Java's NetworkInterface
// lists interfaces with it.

package main

/*
#include <ifaddrs.h>
#include <net/if.h>
#include <netinet/in.h>
#include <sys/socket.h>

extern char **environ;

// The i-th entry of libc's current environment, which setenv(3) keeps up to
// date; NULL past the last.
static char *heeler_environ_entry(int i) { return environ[i]; }
*/
import "C"

import (
	"net"
	"os"
	"strings"
	"unsafe"

	"tailscale.com/net/netmon"
)

func init() {
	heelerAdoptEnvironment()
	netmon.RegisterInterfaceGetter(heelerAndroidInterfaces)
}

// heelerAdoptEnvironment sets in Go every variable libc's environment holds
// now that Go's copy lacks or holds differently.
func heelerAdoptEnvironment() {
	for i := C.int(0); ; i++ {
		entry := C.heeler_environ_entry(i)
		if entry == nil {
			return
		}
		name, value, ok := strings.Cut(C.GoString(entry), "=")
		if !ok || name == "" {
			continue
		}
		if current, set := os.LookupEnv(name); !set || current != value {
			os.Setenv(name, value)
		}
	}
}

// heelerAndroidInterfaces lists the device's interfaces with their IPv4 and
// IPv6 addresses, in getifaddrs' order. MTU is unknown here and left 0.
func heelerAndroidInterfaces() ([]netmon.Interface, error) {
	var head *C.struct_ifaddrs
	if rc, err := C.getifaddrs(&head); rc != 0 {
		return nil, err
	}
	defer C.freeifaddrs(head)

	var list []netmon.Interface
	index := map[string]int{}
	for a := head; a != nil; a = a.ifa_next {
		name := C.GoString(a.ifa_name)
		i, seen := index[name]
		if !seen {
			i = len(list)
			index[name] = i
			list = append(list, netmon.Interface{
				Interface: &net.Interface{
					Index: int(C.if_nametoindex(a.ifa_name)),
					Name:  name,
					Flags: heelerInterfaceFlags(uint(a.ifa_flags)),
				},
				// Non-nil, so netmon never falls back to the netlink
				// lookup an interface without addresses would make.
				AltAddrs: []net.Addr{},
			})
		}
		if prefix := heelerPrefix(a); prefix != nil {
			list[i].AltAddrs = append(list[i].AltAddrs, prefix)
		}
	}
	return list, nil
}

func heelerInterfaceFlags(raw uint) net.Flags {
	var flags net.Flags
	for bit, flag := range map[uint]net.Flags{
		C.IFF_UP: net.FlagUp, C.IFF_BROADCAST: net.FlagBroadcast, C.IFF_LOOPBACK: net.FlagLoopback,
		C.IFF_POINTOPOINT: net.FlagPointToPoint, C.IFF_MULTICAST: net.FlagMulticast, C.IFF_RUNNING: net.FlagRunning,
	} {
		if raw&bit != 0 {
			flags |= flag
		}
	}
	return flags
}

// heelerPrefix is the entry's address with its netmask, or nil for an entry
// that is not IPv4 or IPv6 (link-layer entries).
func heelerPrefix(a *C.struct_ifaddrs) *net.IPNet {
	if a.ifa_addr == nil {
		return nil
	}
	switch a.ifa_addr.sa_family {
	case C.AF_INET:
		ip := C.GoBytes(unsafe.Pointer(&(*C.struct_sockaddr_in)(unsafe.Pointer(a.ifa_addr)).sin_addr), 4)
		mask := net.CIDRMask(32, 32)
		if a.ifa_netmask != nil {
			mask = C.GoBytes(unsafe.Pointer(&(*C.struct_sockaddr_in)(unsafe.Pointer(a.ifa_netmask)).sin_addr), 4)
		}
		return &net.IPNet{IP: net.IP(ip), Mask: net.IPMask(mask)}
	case C.AF_INET6:
		ip := C.GoBytes(unsafe.Pointer(&(*C.struct_sockaddr_in6)(unsafe.Pointer(a.ifa_addr)).sin6_addr), 16)
		mask := net.CIDRMask(128, 128)
		if a.ifa_netmask != nil {
			mask = C.GoBytes(unsafe.Pointer(&(*C.struct_sockaddr_in6)(unsafe.Pointer(a.ifa_netmask)).sin6_addr), 16)
		}
		return &net.IPNet{IP: net.IP(ip), Mask: net.IPMask(mask)}
	}
	return nil
}
