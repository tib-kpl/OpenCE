/*
HOST_HTTPS.H

The Android guest and host share this declaration (and the PS5's and
the Switch's hosts' calls of it). The import stub jumps straight to the
host, so the call keeps its six arguments in registers, and the sizes and
the answer travel in a structure of 32-bit members (tools/check_host_imports.py).
*/

#ifndef HOST_HTTPS_H
#define HOST_HTTPS_H

/* host_https_get's buffers' sizes and its answer, 32-bit members alone (the
hosts' struct host_https_sizes, port/android/host, port/switch/host): a
call of more than six arguments would put pointers on the stack */
struct host_https_sizes
{
	int headers_size;
	int body_capacity;
	int error_size;
	/* the answer: its status, and how much of the body came */
	int status;
	int body_size;
};
/* a GET of an https:// url (port/linux/src/master_list.c): 1 with the
status, the headers ("Name: value" lines) and up to body_capacity bytes of
the body (its size in body_size), else 0 and why in error; request_headers
(NULL for none) are header lines sent with it, which a host may
refuse (0) */
int host_https_get(const char *url, char *headers, char *body, char *error, struct host_https_sizes *sizes,
	const char *request_headers);

#endif
