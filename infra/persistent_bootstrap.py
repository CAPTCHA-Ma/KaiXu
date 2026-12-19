"""Wait for the local S3 gateway and initialize its private bucket once."""

import time

from botocore.exceptions import ClientError, EndpointConnectionError
from kaixu_api.core.config import get_settings
from kaixu_api.modules.resources.objects import client

settings = get_settings()
with client(settings) as s3:
    for attempt in range(30):
        try:
            if settings.s3_bucket not in {
                b["Name"] for b in s3.list_buckets()["Buckets"]
            }:
                s3.create_bucket(Bucket=settings.s3_bucket)
            break
        except (ClientError, EndpointConnectionError):
            if attempt == 29:
                raise
            time.sleep(2)
