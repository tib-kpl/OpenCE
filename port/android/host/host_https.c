/*
HOST_HTTPS.C

The master servers and Community Maps use the host's HTTPS client
(port/linux/src/posix_update.c). The guest has no TLS of its own.
*/

#include "host_https.h"
#include "../../linux/src/update.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

int host_https_get(const char *url, char *headers, char *body, char *error, struct host_https_sizes *sizes)
{
	struct update_response response;
	char error[256];

	sizes->status = 0;
	sizes->body_size = 0;
	if (!update_https_request("GET", url, NULL, NULL, 0, (unsigned long)sizes->body_capacity, &response, error,
		sizes->error_size))
	{
		return 0;
	}
	sizes->status = response.status;
	snprintf(headers, (size_t)sizes->headers_size, "%s", response.headers);
	if (response.body_size > (unsigned long)sizes->body_capacity)
		response.body_size = (unsigned long)sizes->body_capacity;
	memcpy(body, response.body, response.body_size);
	sizes->body_size = (int)response.body_size;
	free(response.body);
	return 1;
}
