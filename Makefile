.PHONY: test test-extended

test:
	timeout 180s sh -ec 'cd server && go test ./... && cd ../app && gradle jvmTest'

test-extended:
	timeout 900s sh -ec 'cd api && npx --yes @redocly/cli@2.99.0 lint --extends=minimal openapi.yaml && \
		cd ../server && go vet ./... && cd ../app && ./test-server.sh --with-server-tests'
