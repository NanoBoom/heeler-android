/*
 * Starts a tsnet node through libtailscale on Android, as the app does, and
 * reports what it reached: the backend state (Running, or NeedsLogin with
 * the sign-in URL), the node's tailnet addresses, and, given HOST:PORT, the
 * first line a TCP peer sends (an SSH banner). smoke-tailscale.sh runs it
 * from adb shell.
 *
 * usage: tailscale-probe STATE_DIR CONTROL_URL HOSTNAME AUTH_KEY|- [HOST:PORT]
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#include "tailscale.h"

extern void heeler_tailscale_disable_log_upload(void);
extern int heeler_tailscale_wait_ready(tailscale sd, unsigned timeout_ms, char *state_out, size_t state_len);
extern int heeler_tailscale_status_json_ex(tailscale sd, int include_peers, char **json_out);
extern int heeler_tailscale_dial_timeout(tailscale sd, const char *network, const char *addr, unsigned timeout_ms,
                                         tailscale_conn *conn_out);

static int fail(tailscale sd, const char *what) {
    char message[512] = "";
    tailscale_errmsg(sd, message, sizeof message);
    printf("FAIL %s: %s\n", what, message);
    return 1;
}

int main(int argc, char **argv) {
    if (argc < 5) {
        fprintf(stderr, "usage: %s STATE_DIR CONTROL_URL HOSTNAME AUTH_KEY|- [HOST:PORT]\n", argv[0]);
        return 2;
    }
    heeler_tailscale_disable_log_upload();
    tailscale sd = tailscale_new();
    tailscale_set_dir(sd, argv[1]);
    tailscale_set_control_url(sd, argv[2]);
    tailscale_set_hostname(sd, argv[3]);
    if (strcmp(argv[4], "-") != 0) tailscale_set_authkey(sd, argv[4]);
    tailscale_set_logfd(sd, -1);
    if (tailscale_start(sd) != 0) return fail(sd, "start");

    char state[64] = "";
    if (heeler_tailscale_wait_ready(sd, 60000, state, sizeof state) != 0) {
        printf("state %s\n", state);
        return fail(sd, "wait_ready");
    }
    printf("state %s\n", state);

    char *json = NULL;
    if (heeler_tailscale_status_json_ex(sd, 0, &json) == 0 && json) {
        const char *auth = strstr(json, "\"AuthURL\":\"");
        if (auth) {
            auth += strlen("\"AuthURL\":\"");
            const char *end = strchr(auth, '"');
            if (end && end > auth) printf("authURL %.*s\n", (int)(end - auth), auth);
        }
        free(json);
    }
    if (strcmp(state, "Running") != 0) {
        tailscale_close(sd);
        return 0;
    }

    char ips[256] = "";
    if (tailscale_getips(sd, ips, sizeof ips) != 0) return fail(sd, "getips");
    printf("ips %s\n", ips);

    if (argc > 5) {
        tailscale_conn conn;
        if (heeler_tailscale_dial_timeout(sd, "tcp", argv[5], 30000, &conn) != 0) return fail(sd, "dial");
        char line[256];
        ssize_t n = read(conn, line, sizeof line - 1);
        if (n <= 0) return fail(sd, "read");
        line[n] = 0;
        line[strcspn(line, "\r\n")] = 0;
        printf("banner %s\n", line);
        close(conn);
    }
    tailscale_close(sd);
    return 0;
}
