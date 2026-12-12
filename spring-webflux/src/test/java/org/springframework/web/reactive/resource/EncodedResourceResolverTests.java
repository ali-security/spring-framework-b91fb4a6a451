/*
 * Copyright 2002-2018 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.web.reactive.resource;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.test.MockServerHttpRequest;
import org.springframework.mock.web.test.server.MockServerWebExchange;
import org.springframework.util.FileCopyUtils;

import static org.junit.Assert.*;

/**
 * Unit tests for {@link EncodedResourceResolver}.
 *
 * @author Rossen Stoyanchev
 */
public class EncodedResourceResolverTests {

	private static final Duration TIMEOUT = Duration.ofSeconds(5);


	private ResourceResolverChain resolver;

	private List<Resource> locations;


	@BeforeClass
	public static void createGzippedResources() throws IOException {
		createGzippedFile("/js/foo.js");
		createGzippedFile("foo.css");
	}

	static void createGzippedFile(String filePath) throws IOException {
		Resource location = new ClassPathResource("test/", EncodedResourceResolverTests.class);
		Resource resource = new FileSystemResource(location.createRelative(filePath).getFile());

		Path gzFilePath = Paths.get(resource.getFile().getAbsolutePath() + ".gz");
		Files.deleteIfExists(gzFilePath);

		File gzFile = Files.createFile(gzFilePath).toFile();
		GZIPOutputStream out = new GZIPOutputStream(new FileOutputStream(gzFile));
		FileCopyUtils.copy(resource.getInputStream(), out);
		gzFile.deleteOnExit();
	}


	@Before
	public void setup() {
		Cache cache = new ConcurrentMapCache("resourceCache");

		VersionResourceResolver versionResolver = new VersionResourceResolver();
		versionResolver.setStrategyMap(Collections.singletonMap("/**", new ContentVersionStrategy()));

		List<ResourceResolver> resolvers = new ArrayList<>();
		resolvers.add(new CachingResourceResolver(cache));
		resolvers.add(new EncodedResourceResolver());
		resolvers.add(versionResolver);
		resolvers.add(new PathResourceResolver());
		this.resolver = new DefaultResourceResolverChain(resolvers);

		this.locations = new ArrayList<>();
		this.locations.add(new ClassPathResource("test/", getClass()));
		this.locations.add(new ClassPathResource("testalternatepath/", getClass()));
	}


	@Test
	public void resolveGzipped() {

		MockServerWebExchange exchange = MockServerWebExchange.from(
				MockServerHttpRequest.get("").header("Accept-Encoding", "gzip"));

		String file = "js/foo.js";
		Resource actual = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertEquals(getResource(file + ".gz").getDescription(), actual.getDescription());
		assertEquals(getResource(file).getFilename(), actual.getFilename());

		assertTrue(actual instanceof HttpResource);
		HttpHeaders headers = ((HttpResource) actual).getResponseHeaders();
		assertEquals("gzip", headers.getFirst(HttpHeaders.CONTENT_ENCODING));
		assertEquals("Accept-Encoding", headers.getFirst(HttpHeaders.VARY));
	}

	@Test
	public void resolveGzippedWithVersion() {

		MockServerWebExchange exchange = MockServerWebExchange.from(
				MockServerHttpRequest.get("").header("Accept-Encoding", "gzip"));

		String file = "foo-e36d2e05253c6c7085a91522ce43a0b4.css";
		Resource actual = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertEquals(getResource("foo.css.gz").getDescription(), actual.getDescription());
		assertEquals(getResource("foo.css").getFilename(), actual.getFilename());
		assertTrue(actual instanceof HttpResource);
	}

	@Test
	public void resolveFromCacheWithEncodingVariants() {

		// 1. Resolve, and cache .gz variant

		MockServerWebExchange exchange = MockServerWebExchange.from(
				MockServerHttpRequest.get("").header("Accept-Encoding", "gzip"));

		String file = "js/foo.js";
		Resource resolved = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertEquals(getResource(file + ".gz").getDescription(), resolved.getDescription());
		assertEquals(getResource(file).getFilename(), resolved.getFilename());
		assertTrue(resolved instanceof HttpResource);

		// 2. Resolve unencoded resource

		exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/js/foo.js"));
		resolved = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertEquals(getResource(file).getDescription(), resolved.getDescription());
		assertEquals(getResource(file).getFilename(), resolved.getFilename());
		assertFalse(resolved instanceof HttpResource);
	}

	@Test  // gh-CVE-2026-22741
	public void resolveWithContentCodingSubstringOnly() {
		String file = "js/foo.js";
		for (String acceptEncoding : new String[] {"x-gzip", "nogzip", "gzipped", "deflate;x=gzip", "identity, gzip-stream"}) {
			MockServerWebExchange exchange = MockServerWebExchange.from(
					MockServerHttpRequest.get("/js/foo.js").header("Accept-Encoding", acceptEncoding));
			Resource resolved = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

			// The header merely contains "gzip" as a substring, it is not an accepted coding
			assertFalse(acceptEncoding, resolved instanceof HttpResource);
			assertEquals(acceptEncoding, getResource(file).getDescription(), resolved.getDescription());
		}
	}

	@Test  // gh-CVE-2026-22741
	public void cacheNotPoisonedByContentCodingSubstring() {
		String file = "js/foo.js";

		// 1. An attacker sends a header that is not an accepted coding but contains "gzip".
		// The caching resolver derives no coding from it, so the plain cache key is used.
		MockServerWebExchange exchange = MockServerWebExchange.from(
				MockServerHttpRequest.get("/js/foo.js").header("Accept-Encoding", "x-gzip"));
		Resource resolved = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertFalse(resolved instanceof HttpResource);
		assertEquals(getResource(file).getDescription(), resolved.getDescription());

		// 2. A client that does not accept any encoding must not be served the cached .gz variant.
		exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/js/foo.js"));
		Resource cached = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

		assertFalse(cached instanceof HttpResource);
		assertEquals(getResource(file).getDescription(), cached.getDescription());
	}

	@Test  // gh-CVE-2026-22741
	public void resolveWithAcceptedContentCodingToken() {
		String file = "js/foo.js";
		for (String acceptEncoding : new String[] {"gzip", "GZIP", " gzip ", "gzip;q=1.0", "deflate, gzip ; q=0.9", "gzip , br"}) {
			MockServerWebExchange exchange = MockServerWebExchange.from(
					MockServerHttpRequest.get("/js/foo.js").header("Accept-Encoding", acceptEncoding));
			Resource resolved = this.resolver.resolveResource(exchange, file, this.locations).block(TIMEOUT);

			assertTrue(acceptEncoding, resolved instanceof HttpResource);
			assertEquals(acceptEncoding, getResource(file + ".gz").getDescription(), resolved.getDescription());
			assertEquals(acceptEncoding, getResource(file).getFilename(), resolved.getFilename());
		}
	}

	@Test  // SPR-13149
	public void resolveWithNullRequest() {

		String file = "js/foo.js";
		Resource resolved = this.resolver.resolveResource(null, file, this.locations).block(TIMEOUT);

		assertEquals(getResource(file).getDescription(), resolved.getDescription());
		assertEquals(getResource(file).getFilename(), resolved.getFilename());
	}

	private Resource getResource(String filePath) {
		return new ClassPathResource("test/" + filePath, getClass());
	}

}
