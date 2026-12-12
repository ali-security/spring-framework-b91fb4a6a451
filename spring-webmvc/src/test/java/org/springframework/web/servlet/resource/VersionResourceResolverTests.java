/*
 * Copyright 2002-2017 the original author or authors.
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
package org.springframework.web.servlet.resource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hamcrest.Matcher;
import org.hamcrest.Matchers;
import org.junit.Before;
import org.junit.Test;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.test.MockHttpServletRequest;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;
import static org.mockito.BDDMockito.*;

/**
 * Unit tests for {@link VersionResourceResolver}
 *
 * @author Brian Clozel
 * @author Sam Brannen
 */
public class VersionResourceResolverTests {

	private List<Resource> locations;

	private VersionResourceResolver resolver;

	private ResourceResolverChain chain;

	private VersionStrategy versionStrategy;


	@Before
	public void setup() {
		this.locations = new ArrayList<>();
		this.locations.add(new ClassPathResource("test/", getClass()));
		this.locations.add(new ClassPathResource("testalternatepath/", getClass()));

		this.resolver = new VersionResourceResolver();
		this.chain = mock(ResourceResolverChain.class);
		this.versionStrategy = mock(VersionStrategy.class);
	}

	@Test
	public void resolveResourceExisting() throws Exception {
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(expected);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertEquals(expected, actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
		verify(this.versionStrategy, never()).extractVersion(file);
	}

	@Test
	public void resolveResourceNoVersionStrategy() throws Exception {
		String file = "missing.css";
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);

		this.resolver.setStrategyMap(Collections.emptyMap());
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertNull(actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
	}

	@Test
	public void resolveResourceNoVersionInPath() throws Exception {
		String file = "bar.css";
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);
		given(this.versionStrategy.extractVersion(file)).willReturn("");

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, file, this.locations, this.chain);
		assertNull(actual);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
		verify(this.versionStrategy, times(1)).extractVersion(file);
	}

	@Test
	public void resolveResourceNoResourceAfterVersionRemoved() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);
		assertNull(actual);
		verify(this.versionStrategy, times(1)).removeVersion(versionFile, version);
	}

	@Test
	public void resolveResourceVersionDoesNotMatch() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(expected);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);
		given(this.versionStrategy.getResourceVersion(expected)).willReturn("newer-version");

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);
		assertNull(actual);
		verify(this.versionStrategy, times(1)).getResourceVersion(expected);
	}

	@Test
	public void resolveResourceSuccess() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String file = "bar.css";
		Resource expected = new ClassPathResource("test/" + file, getClass());
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/resources/bar-version.css");
		given(this.chain.resolveResource(request, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(request, file, this.locations)).willReturn(expected);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(file);
		given(this.versionStrategy.getResourceVersion(expected)).willReturn(version);

		this.resolver
				.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(request, versionFile, this.locations, this.chain);
		assertEquals(expected.getFilename(), actual.getFilename());
		verify(this.versionStrategy, times(1)).getResourceVersion(expected);
		assertThat(actual, instanceOf(HttpResource.class));
		assertEquals("\"" + version + "\"", ((HttpResource)actual).getResponseHeaders().getETag());
	}

	@Test
	public void resolveResourceRemovesVersionOnlyOnce() throws Exception {
		String versionFile = "css/.-sha./.-sha./secret-sha.css";
		String file = "css/.-sha./.-sha./secret.css";
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.chain.resolveResource(null, file, this.locations)).willReturn(null);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", new ContentVersionStrategy()));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);
		assertNull(actual);
		verify(this.chain, times(1)).resolveResource(null, versionFile, this.locations);
		verify(this.chain, times(1)).resolveResource(null, file, this.locations);
		verifyNoMoreInteractions(this.chain);
	}

	@Test
	public void resolveResourceWithTraversalAfterVersionRemoved() throws Exception {
		// "../secret" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved(".-sha./secret");
	}

	@Test
	public void resolveResourceWithEncodedTraversalAfterVersionRemoved() throws Exception {
		// "a-sha.b/%2e%2e/%2e%2e/secret" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/%2e%2e/%2e%2-shae/secret");
	}

	@Test
	public void resolveResourceWithWebInfAfterVersionRemoved() throws Exception {
		// "a-sha.b/WEB-INF/web" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/WEB-I-shaNF/web");
		// "a-sha.b/META-INF/MANIFEST" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/META-I-shaNF/MANIFEST");
	}

	@Test  // CVE-2026-41843
	public void resolveResourceWithProtectedDirectoryInDifferentCaseAfterVersionRemoved() throws Exception {
		// "a-sha.b/web-inf/web" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/web-i-shanf/web");
		// "a-sha.b/Web-Inf/web" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/Web-I-shanf/web");
		// "a-sha.b/meta-inf/MANIFEST" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/meta-i-shanf/MANIFEST");
		// "a-sha.b/%77eb-inf/web" (encoded "web-inf") once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("a-sha.b/%77eb-i-shanf/web");
	}

	@Test  // CVE-2026-41843
	public void resolveResourceWithTraversalSynthesizedByVersionRemoval() throws Exception {
		// "-sha" occurs twice; deleting *every* occurrence turns this into "../testsecret/secret"
		String versionFile = ".-sha.-sha/testsecret/secret";
		String traversalPath = "../testsecret/secret";
		ContentVersionStrategy strategy = new ContentVersionStrategy();

		// The exploit itself: the version is extracted, and removing it must not synthesize "../"
		assertEquals("sha", strategy.extractVersion(versionFile));
		assertFalse(strategy.removeVersion(versionFile, "sha").contains("../"));

		given(this.chain.resolveResource(any(), any(), any())).willReturn(null);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", strategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);

		assertNull(actual);
		// The traversal path must never reach the rest of the chain
		verify(this.chain, never()).resolveResource(null, traversalPath, this.locations);
	}

	@Test  // CVE-2026-41843
	public void resolveResourceIgnoresTraversalPathAfterVersionRemoved() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		String traversalPath = "../testsecret/secret.txt";
		given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
		given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
		given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(traversalPath);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));
		Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);

		assertNull(actual);
		verify(this.chain, never()).resolveResource(null, traversalPath, this.locations);
	}

	@Test  // CVE-2026-41843
	public void resolveResourceIgnoresProtectedDirectoryAfterVersionRemoved() throws Exception {
		String versionFile = "bar-version.css";
		String version = "version";
		Resource expected = new ClassPathResource("test/bar.css", getClass());
		this.resolver.setStrategyMap(Collections.singletonMap("/**", this.versionStrategy));

		// both the canonical and the lower/mixed case forms must be rejected
		for (String protectedPath : new String[] {"WEB-INF/web.xml", "web-inf/web.xml", "Web-Inf/web.xml",
				"META-INF/MANIFEST.MF", "meta-inf/MANIFEST.MF", "Meta-Inf/MANIFEST.MF"}) {
			reset(this.chain, this.versionStrategy);
			given(this.chain.resolveResource(null, versionFile, this.locations)).willReturn(null);
			given(this.chain.resolveResource(null, protectedPath, this.locations)).willReturn(expected);
			given(this.versionStrategy.extractVersion(versionFile)).willReturn(version);
			given(this.versionStrategy.removeVersion(versionFile, version)).willReturn(protectedPath);
			given(this.versionStrategy.getResourceVersion(expected)).willReturn(version);

			Resource actual = this.resolver.resolveResourceInternal(null, versionFile, this.locations, this.chain);

			assertNull(protectedPath, actual);
			verify(this.chain, never()).resolveResource(null, protectedPath, this.locations);
		}
	}

	@Test
	public void resolveResourceWithUrlAfterVersionRemoved() throws Exception {
		// "file:-sha./etc:/passwd" once "-sha" is removed
		testResolveResourceWithInvalidPathAfterVersionRemoved("file:-sha./etc:-sha/passwd");
	}

	private void testResolveResourceWithInvalidPathAfterVersionRemoved(String requestPath) {
		ResourceResolverChain chain = mock(ResourceResolverChain.class);
		given(chain.resolveResource(null, requestPath, this.locations)).willReturn(null);

		this.resolver.setStrategyMap(Collections.singletonMap("/**", new ContentVersionStrategy()));
		Resource actual = this.resolver.resolveResourceInternal(null, requestPath, this.locations, chain);
		assertNull(actual);
		verify(chain, times(1)).resolveResource(null, requestPath, this.locations);
		verifyNoMoreInteractions(chain);
	}

	@Test
	public void getStrategyForPath() throws Exception {
		Map<String, VersionStrategy> strategies = new HashMap<>();
		VersionStrategy jsStrategy = mock(VersionStrategy.class);
		VersionStrategy catchAllStrategy = mock(VersionStrategy.class);
		strategies.put("/**", catchAllStrategy);
		strategies.put("/**/*.js", jsStrategy);
		this.resolver.setStrategyMap(strategies);

		assertEquals(catchAllStrategy, this.resolver.getStrategyForPath("foo.css"));
		assertEquals(catchAllStrategy, this.resolver.getStrategyForPath("foo-js.css"));
		assertEquals(jsStrategy, this.resolver.getStrategyForPath("foo.js"));
		assertEquals(jsStrategy, this.resolver.getStrategyForPath("bar/foo.js"));
	}

	// SPR-13883
	@Test
	public void shouldConfigureFixedPrefixAutomatically() throws Exception {

		this.resolver.addFixedVersionStrategy("fixedversion", "/js/**", "/css/**", "/fixedversion/css/**");

		Matcher<VersionStrategy> matcher = Matchers.instanceOf(FixedVersionStrategy.class);
		assertThat(this.resolver.getStrategyMap().size(), is(4));
		assertThat(this.resolver.getStrategyForPath("js/something.js"), matcher);
		assertThat(this.resolver.getStrategyForPath("fixedversion/js/something.js"), matcher);
		assertThat(this.resolver.getStrategyForPath("css/something.css"), matcher);
		assertThat(this.resolver.getStrategyForPath("fixedversion/css/something.css"), matcher);
	}

	@Test // SPR-15372
	public void resolveUrlPathNoVersionStrategy() throws Exception {
		given(this.chain.resolveUrlPath("/foo.css", this.locations)).willReturn("/foo.css");
		String resolved = this.resolver.resolveUrlPathInternal("/foo.css", this.locations, this.chain);
		assertThat(resolved, is("/foo.css"));
	}


}
