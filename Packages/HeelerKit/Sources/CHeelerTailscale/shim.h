#ifndef CHEELER_TAILSCALE_H
#define CHEELER_TAILSCALE_H

// libtailscale (tsnet behind a C API) as android/scripts/build-overlay-native.sh
// builds it for Android: libtailscale.so with tailscale.h's calls and Heeler's
// heeler_tailscale_* additions (heeler-overlay-natives,
// native/tailscale/heeler_tailscale.go; the iOS app's CTailscale.h declares the
// same). Only HeelerAndroid's Android build imports this module.

#include <stddef.h>
#include <stdint.h>

typedef int tailscale;
typedef int tailscale_conn;

extern tailscale tailscale_new(void);
extern int tailscale_start(tailscale sd);
extern int tailscale_close(tailscale sd);
extern int tailscale_set_dir(tailscale sd, const char *dir);
extern int tailscale_set_hostname(tailscale sd, const char *hostname);
extern int tailscale_set_authkey(tailscale sd, const char *authkey);
extern int tailscale_set_control_url(tailscale sd, const char *control_url);
extern int tailscale_set_logfd(tailscale sd, int fd);
extern int tailscale_dial(tailscale sd, const char *network, const char *addr, tailscale_conn *conn_out);
extern int tailscale_errmsg(tailscale sd, char *buf, size_t buflen);

extern void heeler_tailscale_disable_log_upload(void);
extern int heeler_tailscale_log_upload_state(void);
extern int heeler_tailscale_logout(int sd, int timeout_millis);
extern int heeler_tailscale_suspend(tailscale sd);
extern int heeler_tailscale_wake(tailscale sd, const char *default_ifname, int network_changed);
extern int heeler_tailscale_wait_ready(tailscale sd, uint32_t timeout_ms, char *state_out, size_t state_len);
extern int heeler_tailscale_status_json_ex(tailscale sd, int include_peers, char **json_out);
extern int heeler_tailscale_dial_timeout(tailscale sd, const char *network, const char *addr, uint32_t timeout_ms,
                                         tailscale_conn *conn_out);

#endif
