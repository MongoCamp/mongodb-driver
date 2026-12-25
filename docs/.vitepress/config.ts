import Unocss from 'unocss/vite'
import {defineConfig} from 'vitepress'
import fs from 'fs'

export default defineConfig({
    lang: 'en-US',
    title: 'MongoCamp MongoDB Driver',
    description: 'MongoCamp MongoDB Driver fka. simple-mongo. The easy way to connect scala to MongoDB.',

    lastUpdated: true,

    themeConfig: {
        logo: '/logo_without_text.png',

        nav: nav(),
        search: {
            provider: 'local'
        },

        sidebar: {
            '/documentation/': sidebarDocumentation()
            // '/config/': sidebarConfig(),
            // '/plugins/': sidebarPlugins()
        },

        editLink: {
            pattern: 'https://github.com/MongoCamp/mongodb-driver/edit/main/docs/:path',
            text: 'Edit this page on GitHub'
        },

        socialLinks: [
            {icon: 'github', link: 'https://github.com/MongoCamp/mongodb-driver'}
        ],

        footer: {
            message: 'Released under the Apache License 2.0.',
            copyright: 'Copyright © 2023 - MongoCamp Team'
        },

    },
    markdown: {
        config: (md) => {
            // the changelog is generated from commit messages: <toString> is no HTML there and [x](a) is no link, both would break the build
            const validateLink = md.validateLink
            md.core.ruler.before('normalize', 'generated-changelog', (state) => {
                const generated = state.env.relativePath === 'changelog.md'
                state.md.options.html = !generated
                state.md.validateLink = (url) => validateLink(url) && (!generated || /^https?:/.test(url))
            })
        },
    },
    vite: {
        plugins: [
            Unocss({
                configFile: 'docs/uno.config.ts',
            }),
        ],
    },

})

function nav() {
    var versionInfos = JSON.parse(fs.readFileSync('docs/versions.json', 'utf-8'))

    return [
        {
            text: 'Documentation',
            items: [
                {text: 'Getting Started', link: '/documentation/getting-started'},
                {text: 'Database', link: '/documentation/database/'},
                {text: 'MongoDAO', link: '/documentation/mongo-dao/'},
                {text: 'GridFsDAO', link: '/documentation/gridfs-dao/'},
                {text: 'Collection', link: '/documentation/collection/'},
                {text: 'Sync', link: '/documentation/sync'},
                {text: 'LocalServer', link: '/documentation/local-server'},
                {text: 'Scala Compatibility', link: '/documentation/scala-compatibility'},
                {text: 'SQL', link: '/documentation/sql/'}
            ]
        },
        {
            text: versionInfos.mongocamp,
            items: [
                {
                    text: 'Changelog',
                    link: '/changelog.html'
                },
            ],
        },

    ]
}

function sidebarDocumentation() {
    return [
        {
            text: 'Getting Started',
            link: '/documentation/getting-started'
        },
        {
            text: 'Scala Compatibility',
            link: '/documentation/scala-compatibility'
        },
        {
            text: 'Migration 4.0',
            link: '/documentation/migration-4.0'
        },
        {
            text: 'Database',
            link: '/documentation/database/',
            collapsible: true,
            collapsed: true,
            items: [
                {text: 'Introduction', link: '/documentation/database/'},
                {text: 'Mongo Config', link: '/documentation/database/config'},
                {text: 'DatabaseProvider', link: '/documentation/database/provider'},
                {text: 'Transactions', link: '/documentation/database/transactions'},
                {text: 'Collection Management', link: '/documentation/database/collections'},
                {text: 'Reactive Streams', link: '/documentation/database/reactive-streams'},
                {text: 'Bson', link: '/documentation/database/bson'},
                {text: 'Relationships', link: '/documentation/database/relationships'},
                {text: 'Lucene Query', link: '/documentation/database/lucene'}
            ]
        },
        {
            text: 'MongoDAO',
            link: '/documentation/mongo-dao/',
            collapsible: true,
            collapsed: true,
            items: [
                {text: 'Introduction', link: '/documentation/mongo-dao/'},
                {text: 'MongoDAO Base', link: '/documentation/mongo-dao/base'},
                {text: 'CRUD Functions', link: '/documentation/mongo-dao/crud'},
                {text: 'Search Functions', link: '/documentation/mongo-dao/search'},
                {text: 'Find-and-Modify', link: '/documentation/mongo-dao/find-and-modify'},
                {text: 'Change Streams', link: '/documentation/mongo-dao/change-streams'}
            ]
        },
        {
            text: 'GridFsDAO',
            link: '/documentation/gridfs-dao/',
            collapsible: true,
            collapsed: true,
            items: [
                {text: 'Introduction', link: '/documentation/gridfs-dao/'},
                {text: 'CRUD Functions', link: '/documentation/gridfs-dao/crud'},
                {text: 'Metadata', link: '/documentation/gridfs-dao/metadata'}
            ]
        },
        {
            text: 'Collection',
            link: '/documentation/collection/',
            collapsible: true,
            collapsed: true,
            items: [
                {text: 'Introduction', link: '/documentation/collection/'},
                {text: 'Aggregation', link: '/documentation/collection/aggregation'},
                {text: 'Pagination', link: '/documentation/collection/pagination'},
                {text: 'Schema analyse', link: '/documentation/collection/analyse-schema'},
            ]
        },
        {
            text: 'Sync',
            link: '/documentation/sync'
        },
        {
            text: 'SQL',
            link: '/documentation/sql/',
            items: [
                {text: 'Introduction', link: '/documentation/sql/'},
                {text: 'Query Holder', link: '/documentation/sql/queryholder'},
                {text: 'JDBC driver', link: '/documentation/sql/jdbc-driver'},
            ],
            collapsible: true,
            collapsed: true,
        },
        {
            text: 'Known Issues',
            link: '/documentation/known-issues/', items: [
                {text: 'Json Converter', link: '/documentation/known-issues/json-converter'},
            ],
            collapsible: true,
            collapsed: true,
        },
        {
            text: 'LocalServer',
            link: '/documentation/local-server'
        },
    ]
}
