// Build one API from a trusted SCM branch and preview its DEV changes.
pipeline {
    agent any
    parameters {
        string(name: 'API_FOLDER', defaultValue: 'apis/billing/payments', description: 'Repository folder: apis/<domain>/<api>')
    }
    options {
        disableConcurrentBuilds()
        timeout(time: 10, unit: 'MINUTES')
    }
    stages {
        stage('Select API and DEV configuration') {
            steps {
                script {
                    def folder = params.API_FOLDER.trim()
                    def slug = '[a-z0-9]+(?:-[a-z0-9]+)*'
                    if (!(folder ==~ "apis/${slug}/${slug}")) {
                        error('Expected apis/<domain>/<api> using lowercase letters, digits and single hyphens')
                    }
                    def parts = folder.tokenize('/')
                    env.CONTRACT = "${folder}/openapi.yaml"
                    env.DEV_PATCH = "environments/nonprod/dev/apis/${parts[1]}/${parts[2]}.yaml"
                    env.API_NAME = "${parts[1]}-${parts[2]}"
                    env.OWNER_TAG = "owner-${env.API_NAME}"
                    env.ARTIFACT_DIR = "build/${parts[1]}/${parts[2]}"
                    if (!fileExists(env.CONTRACT) || !fileExists(env.DEV_PATCH)) {
                        error("Missing contract or DEV configuration for ${folder}")
                    }
                    echo "Selected ${folder} for spire-dev with tag ${env.OWNER_TAG}"
                }
                sh '''
                    set -eu
                    for contract in apis/*/*/openapi.yaml; do
                        folder=${contract%/openapi.yaml}
                        domain=${folder%/*}
                        if [ "${domain##*/}-${folder##*/}" = "$API_NAME" ] && [ "$contract" != "$CONTRACT" ]; then
                            echo "Ambiguous Kong name $API_NAME also used by $contract" >&2
                            exit 1
                        fi
                    done
                '''
            }
        }
        stage('Download and verify decK') {
            steps {
                dir('.tools') {
                    deleteDir()
                    sh '''
                        set -eu
                        curl -fsSL --retry 3 -o deck.tar.gz \
                          https://github.com/Kong/deck/releases/download/v1.70.0/deck_1.70.0_linux_amd64.tar.gz
                        echo '699efa3af4d00f7ab697a5cbb6d08cf349bf0f3840f9f087a4bf93679988ebf0  deck.tar.gz' | sha256sum -c -
                        tar -xzf deck.tar.gz
                        ./deck version
                    '''
                }
            }
        }
        stage('Generate Kong configuration') {
            steps {
                sh '''
                    set -eu
                    mkdir -p "$ARTIFACT_DIR"
                    # Keep relative OpenAPI references relative to the original contract.
                    spec=$(mktemp "${CONTRACT%/*}/.jenkins-openapi.XXXXXX")
                    trap 'rm -f "$spec"' EXIT
                    .tools/deck file patch -s "$CONTRACT" --selector '$' --value 'x-kong-name:"'"$API_NAME"'"' -o "$spec"
                    .tools/deck file openapi2kong --uuid-base "$API_NAME" --select-tag "$OWNER_TAG" -s "$spec" -o "$ARTIFACT_DIR/generated.yaml"
                '''
            }
        }
        stage('Apply DEV settings and validate') {
            steps {
                sh '''
                    set -eu
                    .tools/deck file patch "$DEV_PATCH" -s "$ARTIFACT_DIR/generated.yaml" -o "$ARTIFACT_DIR/kong.yaml"
                    .tools/deck file validate "$ARTIFACT_DIR/kong.yaml"
                '''
                archiveArtifacts artifacts: "${env.ARTIFACT_DIR}/kong.yaml", fingerprint: true
            }
        }
        stage('Preview changes in spire-dev') {
            steps {
                withCredentials([string(credentialsId: 'konnect-cicd-dev-token', variable: 'DECK_KONNECT_TOKEN')]) {
                    sh '''
                        set +x
                        .tools/deck gateway diff "$ARTIFACT_DIR/kong.yaml" --konnect-addr https://us.api.konghq.com --konnect-control-plane-name spire-dev --select-tag "$OWNER_TAG"
                    '''
                }
            }
        }
    }
}
